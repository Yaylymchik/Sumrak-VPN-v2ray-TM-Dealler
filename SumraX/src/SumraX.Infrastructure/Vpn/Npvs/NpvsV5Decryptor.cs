using System.Buffers.Binary;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace SumraX.Infrastructure.Vpn.Npvs;

public sealed class NpvsV5DecryptResult
{
    public IReadOnlyList<string> V2rayJsonConfigs { get; init; } = [];
    public IReadOnlyList<string> ShareLinks { get; init; } = [];
    public string CreatorMessage { get; init; } = "";
}

/// <summary>Decrypts NPVS v5 (Gen2 AppKey / passphrase).</summary>
public static class NpvsV5Decryptor
{
    private static readonly byte[] FieldZeroNonce = new byte[12];
    private static readonly Encoding Utf8 = Encoding.UTF8;

    public static bool IsNpvsV5(ReadOnlySpan<byte> data) =>
        data.Length >= 9
        && data[0] == (byte)'N'
        && data[1] == (byte)'P'
        && data[2] == (byte)'V'
        && data[3] == (byte)'S'
        && data[4] == 5;

    /// <summary>Gen2 method 1 (passphrase/PBKDF2).</summary>
    public static bool IsPassphraseProtected(byte[] data)
    {
        if (!IsNpvsV5(data))
        {
            return false;
        }

        var hdrLen = BinaryPrimitives.ReadInt32BigEndian(data.AsSpan(5));
        if (9 + hdrLen > data.Length || hdrLen < 51)
        {
            return false;
        }

        var h = data.AsSpan(9, hdrLen);
        if (h[0] != 1)
        {
            return false;
        }

        return (h[50] & 0xFF) == 1;
    }

    public static string? DecryptToImportPayload(byte[] data, string password = "")
    {
        try
        {
            var decrypted = Decrypt(data, password);
            var chunks = new List<string>();
            foreach (var link in decrypted.ShareLinks)
            {
                chunks.Add(link);
            }

            foreach (var json in decrypted.V2rayJsonConfigs)
            {
                chunks.Add(json);
            }

            var distinct = chunks.Distinct(StringComparer.Ordinal).ToList();
            return distinct.Count > 0 ? string.Join('\n', distinct) : null;
        }
        catch
        {
            return null;
        }
    }

    public static NpvsV5DecryptResult Decrypt(byte[] data, string password = "")
    {
        if (!IsNpvsV5(data))
        {
            throw new InvalidOperationException("Not NPVS v5");
        }

        var hdrLen = BinaryPrimitives.ReadInt32BigEndian(data.AsSpan(5));
        if (9 + hdrLen > data.Length)
        {
            throw new InvalidOperationException("Invalid Gen2 header length");
        }

        var h = data.AsSpan(9, hdrLen).ToArray();
        if (h[0] != 1)
        {
            throw new InvalidOperationException($"Unsupported Gen2 header compression: {h[0]}");
        }

        var configId = h.AsSpan(1, 16).ToArray();
        var method = h[50] & 0xFF;
        var recipients = ReadUInt16Be(h, 51);
        var off = 53 + recipients * (32 + 0x5D);
        var iters = 0;
        byte[] salt;
        byte[] wrap;
        switch (method)
        {
            case 2:
                if (off + 78 > h.Length)
                {
                    throw new InvalidOperationException("AppKey section missing");
                }

                salt = h.AsSpan(off + 2, 16).ToArray();
                wrap = h.AsSpan(off + 18, 60).ToArray();
                off += 78;
                break;
            case 1:
                if (off + 80 > h.Length)
                {
                    throw new InvalidOperationException("Passphrase section missing");
                }

                iters = BinaryPrimitives.ReadInt32BigEndian(h.AsSpan(off));
                salt = h.AsSpan(off + 4, 16).ToArray();
                wrap = h.AsSpan(off + 20, 60).ToArray();
                off += 80;
                break;
            default:
                throw new InvalidOperationException($"Gen2 method {method} requires recipient private key");
        }

        var metaLen = BinaryPrimitives.ReadInt32BigEndian(h.AsSpan(off));
        var metaBlob = h.AsSpan(off + 4, metaLen).ToArray();
        var prefix = h.AsSpan(0, off).ToArray();
        var nonceOff = 9 + hdrLen;
        var nonce = data.AsSpan(nonceOff, 12).ToArray();
        var bodyLen = BinaryPrimitives.ReadInt32BigEndian(data.AsSpan(nonceOff + 12));
        var bodyOff = nonceOff + 16;
        if (bodyOff + bodyLen > data.Length)
        {
            throw new InvalidOperationException("Body length invalid");
        }

        var body = data.AsSpan(bodyOff, bodyLen).ToArray();

        byte[] kdk;
        if (method == 2)
        {
            var tables = NpvsGen2Math.EnsureTables();
            var a16 = NpvsGen2Math.Gen2A16(tables, salt);
            var appKeyPrefix = Utf8.GetBytes("npvtunnel/appkey/v2 ");
            var kdkInput = new byte[appKeyPrefix.Length + a16.Length + configId.Length];
            appKeyPrefix.AsSpan().CopyTo(kdkInput.AsSpan(0, appKeyPrefix.Length));
            a16.AsSpan().CopyTo(kdkInput.AsSpan(appKeyPrefix.Length));
            configId.AsSpan().CopyTo(kdkInput.AsSpan(appKeyPrefix.Length + a16.Length));
            kdk = NpvsV5Crypto.Sha256(kdkInput);
        }
        else
        {
            if (string.IsNullOrEmpty(password))
            {
                throw new InvalidOperationException("NPVS password required");
            }

            kdk = NpvsV5Crypto.Pbkdf2Sha256(password, salt, iters);
        }

        byte[] dek;
        try
        {
            dek = NpvsV5Crypto.ChaCha20Poly1305Decrypt(
                kdk,
                wrap.AsSpan(0, 12),
                wrap.AsSpan(12),
                salt);
        }
        catch
        {
            throw method == 1
                ? new InvalidOperationException("Wrong NPVS password")
                : new InvalidOperationException("AppKey unwrap failed");
        }

        var creatorMessage = "";
        try
        {
            var metaKey = NpvsV5Crypto.HkdfSha256(
                dek,
                nonce,
                Utf8.GetBytes("NPVS-v5/metadata"),
                32);
            var metaBytes = NpvsV5Crypto.ChaCha20Poly1305Decrypt(metaKey, nonce, metaBlob, prefix);
            using var metadata = JsonDocument.Parse(metaBytes);
            creatorMessage = BuildCreatorMessage(metadata.RootElement);
        }
        catch
        {
            // optional metadata
        }

        if (body.Length < 38 || body[0] != (byte)'N' || body[1] != (byte)'P' || body[2] != (byte)'F' || body[3] != 1)
        {
            throw new InvalidOperationException("Invalid NPF body");
        }

        var contentId = body.AsSpan(4, 32).ToArray();
        var count = ReadUInt16Be(body, 36);
        var bOff = 38;
        var fields = new Dictionary<int, byte[]>();
        for (var n = 0; n < count; n++)
        {
            if (bOff + 6 > body.Length)
            {
                break;
            }

            var seq = ReadUInt16Be(body, bOff);
            bOff += 2;
            bOff += 2; // flags
            var blobLen = ReadUInt16Be(body, bOff);
            bOff += 2;
            if (bOff + blobLen > body.Length)
            {
                break;
            }

            var blob = body.AsSpan(bOff, blobLen).ToArray();
            bOff += blobLen;
            var fieldPrefix = Utf8.GetBytes("NPV-fields-v1/field/");
            var fieldInfo = new byte[fieldPrefix.Length + 2];
            fieldPrefix.AsSpan().CopyTo(fieldInfo);
            ShortBe(seq).AsSpan().CopyTo(fieldInfo.AsSpan(fieldPrefix.Length));
            var fieldKey = NpvsV5Crypto.HkdfSha256(dek, contentId, fieldInfo, 32);
            var ptLen = blob.Length - 16;
            if (ptLen < 0)
            {
                continue;
            }

            var aad = BuildFieldAad(contentId, seq, ptLen);
            try
            {
                var pt = NpvsV5Crypto.ChaCha20Poly1305Decrypt(fieldKey, FieldZeroNonce, blob, aad);
                fields[seq] = pt;
            }
            catch
            {
                // skip bad field
            }
        }

        var configs = new List<string>();
        var links = new List<string>();
        if (!fields.TryGetValue(0xFFFF, out var sentinel))
        {
            return new NpvsV5DecryptResult { CreatorMessage = creatorMessage };
        }

        var spec = ParseJsonValue(sentinel);
        if (spec is not JsonObject specObj)
        {
            return new NpvsV5DecryptResult { CreatorMessage = creatorMessage };
        }

        if (specObj["configs"] is not JsonArray arr)
        {
            arr = new JsonArray();
        }

        foreach (var rawCfg in arr)
        {
            if (rawCfg == null)
            {
                continue;
            }

            var cfg = Gen2Substitute(rawCfg, fields);
            if (cfg is not JsonNode cfgNode)
            {
                continue;
            }

            var v2rayJson = ExtractV2rayJson(cfgNode);
            if (v2rayJson != null)
            {
                configs.Add(v2rayJson);
            }

            if (cfgNode is JsonObject cfgObj)
            {
                using var el = JsonDocument.Parse(cfgObj.ToJsonString());
                var link = NpvsV5ShareLinkMapper.LinkFromConfig(el.RootElement);
                if (link != null)
                {
                    links.Add(link);
                }
            }
        }

        return new NpvsV5DecryptResult
        {
            V2rayJsonConfigs = configs.Distinct(StringComparer.Ordinal).ToList(),
            ShareLinks = links.Distinct(StringComparer.Ordinal).ToList(),
            CreatorMessage = creatorMessage,
        };
    }

    private static string BuildCreatorMessage(JsonElement metadata)
    {
        if (!metadata.TryGetProperty("policy", out var policy) || policy.ValueKind != JsonValueKind.Object)
        {
            return "";
        }

        var parts = new[] { "displayMessage", "customServerMessage" }
            .Select(k => policy.TryGetProperty(k, out var el) ? el.GetString()?.Trim() : null)
            .Where(s => !string.IsNullOrEmpty(s))
            .ToList();
        return string.Join('\n', parts!);
    }

    private static byte[] BuildFieldAad(ReadOnlySpan<byte> contentId, int seq, int ptLen)
    {
        var recordPrefix = Utf8.GetBytes("NPV-fields-v1/record/");
        var aad = new byte[recordPrefix.Length + contentId.Length + 2 + 4];
        recordPrefix.AsSpan().CopyTo(aad);
        var offset = recordPrefix.Length;
        contentId.CopyTo(aad.AsSpan(offset));
        offset += contentId.Length;
        ShortBe(seq).CopyTo(aad.AsSpan(offset));
        offset += 2;
        IntBe(ptLen).CopyTo(aad.AsSpan(offset));
        return aad;
    }

    private static byte[] ShortBe(int v) => [(byte)(v >> 8), (byte)v];

    private static byte[] IntBe(int v) => [(byte)(v >> 24), (byte)(v >> 16), (byte)(v >> 8), (byte)v];

    private static int ReadUInt16Be(byte[] buf, int off) =>
        ((buf[off] & 0xFF) << 8) | (buf[off + 1] & 0xFF);

    private static JsonNode? ParseJsonValue(byte[] raw)
    {
        var text = Utf8.GetString(raw).Trim();
        var decoded = NpvsSentinelCodec.DecodeSentinels(text);
        var trimmed = decoded.TrimStart();
        if (trimmed.StartsWith('{') || trimmed.StartsWith('['))
        {
            return JsonNode.Parse(decoded);
        }

        return JsonValue.Create(decoded);
    }

    private static object Gen2FieldText(byte[] raw)
    {
        var s = Utf8.GetString(raw).Trim();
        if (s.Length >= 2 && s.StartsWith('"') && s.EndsWith('"'))
        {
            try
            {
                using var doc = JsonDocument.Parse($"{{\"v\":{s}}}");
                return doc.RootElement.GetProperty("v").GetString() ?? s[1..^1];
            }
            catch
            {
                return s[1..^1];
            }
        }

        return s;
    }

    private static JsonNode? Gen2Substitute(JsonNode? value, IReadOnlyDictionary<int, byte[]> fields)
    {
        if (value is JsonValue jv && TryFieldIndex(jv, out var idx))
        {
            if (fields.TryGetValue(idx, out var raw))
            {
                var txt = Gen2FieldText(raw);
                if (txt is string str)
                {
                    return JsonValue.Create(NpvsSentinelCodec.DecodeSentinels(str));
                }

                return JsonValue.Create(txt?.ToString());
            }

            return value;
        }

        if (value is JsonObject obj)
        {
            var outObj = new JsonObject();
            foreach (var prop in obj)
            {
                outObj[prop.Key] = Gen2Substitute(prop.Value, fields);
            }

            return outObj;
        }

        if (value is JsonArray arr)
        {
            var outArr = new JsonArray();
            foreach (var item in arr)
            {
                outArr.Add(Gen2Substitute(item, fields));
            }

            return outArr;
        }

        return value;
    }

    private static bool TryFieldIndex(JsonValue jv, out int idx)
    {
        if (jv.TryGetValue<int>(out idx))
        {
            return true;
        }

        if (jv.TryGetValue<long>(out var l) && l is >= int.MinValue and <= int.MaxValue)
        {
            idx = (int)l;
            return true;
        }

        idx = 0;
        return false;
    }

    private static string? ExtractV2rayJson(JsonNode cfg)
    {
        if (cfg is not JsonObject cfgObj)
        {
            return null;
        }

        if (cfgObj["v2rayProfile"] is not JsonObject profile)
        {
            return null;
        }

        var v2rayJson = profile["v2rayJson"];
        if (v2rayJson == null)
        {
            return null;
        }

        if (v2rayJson is JsonValue jv && jv.TryGetValue<string>(out var s))
        {
            return s;
        }

        return v2rayJson.ToJsonString();
    }
}