using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using SumraX.Infrastructure.Vpn.Npvs;

namespace SumraX.Infrastructure.Vpn;

/// <summary>
/// Direct happ://crypt5 decryption (RSA + ChaCha20-Poly1305), compatible with newer Happ links.
/// Key table source: open happ-decrypt project (PKCS#8 markers bundled in Assets).
/// </summary>
internal static class HappCrypt5DirectDecryptor
{
    private static readonly Lazy<IReadOnlyDictionary<string, RSA>> Keys = new(LoadKeys);

    /// <summary>Last failure stage for diagnostics (no secrets).</summary>
    public static string? LastFailStage { get; private set; }

    public static int KeyCount => Keys.Value.Count;

    public static bool TryDecrypt(string payload, out string decrypted)
    {
        decrypted = string.Empty;
        if (string.IsNullOrWhiteSpace(payload))
        {
            return false;
        }

        payload = payload.Trim();
        foreach (var candidate in PayloadCandidates(payload))
        {
            if (TryDecryptCandidate(candidate, out decrypted))
            {
                return true;
            }
        }

        return false;
    }

    private static IEnumerable<string> PayloadCandidates(string payload)
    {
        yield return payload;
        if (payload.Contains('%', StringComparison.Ordinal))
        {
            yield return Uri.UnescapeDataString(payload);
        }

        yield return payload.Replace(' ', '+');
    }

    private static bool TryDecryptCandidate(string payload, out string decrypted)
    {
        decrypted = string.Empty;
        try
        {
            var shuffled = SwapBlockHalves(Encoding.UTF8.GetBytes(payload));
            if (shuffled.Length < 8)
            {
                return false;
            }

            Span<byte> markerBytes = stackalloc byte[8];
            shuffled.AsSpan(0, 4).CopyTo(markerBytes);
            shuffled.AsSpan(shuffled.Length - 4, 4).CopyTo(markerBytes[4..]);
            var marker = Encoding.UTF8.GetString(markerBytes);
            if (!Keys.Value.TryGetValue(marker, out var rsa))
            {
                return false;
            }

            var body = shuffled.AsSpan(4, shuffled.Length - 8).ToArray();
            var preferSalted = body.Length > 12 && !(body[12] >= 48 && body[12] <= 57);

            foreach (var salted in new[] { preferSalted, !preferSalted })
            {
                if (TryDecryptBody(body, rsa, salted, out decrypted) && LooksLikeUrl(decrypted))
                {
                    return true;
                }
            }
        }
        catch
        {
            // fall through
        }

        decrypted = string.Empty;
        return false;
    }

    private static string ReorderSixCharChunks(string input)
    {
        var sb = new StringBuilder(input.Length);
        for (var i = 0; i < input.Length; i += 6)
        {
            var len = Math.Min(6, input.Length - i);
            var chunk = input.Substring(i, len);
            if (chunk.Length > 5)
            {
                sb.Append(chunk[1]).Append(chunk[3]).Append(chunk[5])
                    .Append(chunk[0]).Append(chunk[2]).Append(chunk[4]);
            }
            else
            {
                sb.Append(chunk);
            }
        }

        return sb.ToString();
    }

    private static bool TryDecryptBody(byte[] body, RSA rsa, bool salted, out string plaintext)
    {
        plaintext = string.Empty;
        LastFailStage = salted ? "salted:start" : "unsalted:start";
        if (body.Length < 13)
        {
            LastFailStage = "body-short";
            return false;
        }

        var nonce = body.AsSpan(0, 12);
        byte[]? salt = null;
        var lengthStart = 12;
        if (salted)
        {
            if (body.Length < 22)
            {
                return false;
            }

            salt = body.AsSpan(14, 8).ToArray();
            lengthStart = 22;
        }

        try
        {
            var lengthEnd = lengthStart;
            while (lengthEnd < body.Length && body[lengthEnd] is >= 48 and <= 57)
            {
                lengthEnd++;
            }

            if (lengthEnd == lengthStart)
            {
                LastFailStage = "length-missing";
                return false;
            }

            var segmentLength = int.Parse(Encoding.UTF8.GetString(body, lengthStart, lengthEnd - lengthStart));
            var packed = body.AsSpan(lengthEnd);
            if (segmentLength <= 0 || packed.Length == 0 || segmentLength > packed.Length - 1)
            {
                LastFailStage = "segment-length";
                return false;
            }

            LastFailStage = $"segment={segmentLength}";
            var encryptedUrl = Encoding.UTF8.GetString(packed.Slice(1, segmentLength).ToArray());
            var rsaCipher = Convert.FromBase64String(Encoding.UTF8.GetString(packed.Slice(segmentLength + 1).ToArray()));
            var rsaPlain = rsa.Decrypt(rsaCipher, RSAEncryptionPadding.Pkcs1);
            var rsaValue = DecodeBase64Flexible(Encoding.Latin1.GetString(SwapAdjacent(rsaPlain)));
            if (rsaValue.Length != 32)
            {
                LastFailStage = $"rsa-key-len={rsaValue.Length}";
                return false;
            }

            var chachaKey = rsaValue.ToArray();
            if (salt != null)
            {
                for (var i = 0; i < chachaKey.Length; i++)
                {
                    chachaKey[i] ^= salt[i % salt.Length];
                }
            }

            var ciphertext = DecodeBase64Flexible(encryptedUrl);
            var intermediate = NpvsV5Crypto.ChaCha20Poly1305Decrypt(chachaKey, nonce, ciphertext, ReadOnlySpan<byte>.Empty);
            var plainBytes = DecodeBase64Flexible(Encoding.Latin1.GetString(SwapAdjacent(intermediate)));
            plaintext = Encoding.UTF8.GetString(plainBytes).Trim();
            if (plaintext.Length == 0)
            {
                LastFailStage = "plain-empty";
                return false;
            }

            LastFailStage = null;
            return true;
        }
        catch (Exception ex)
        {
            LastFailStage = $"{(salted ? "salted" : "unsalted")}:{ex.GetType().Name}";
            return false;
        }
    }

    private static byte[] SwapBlockHalves(byte[] bytes)
    {
        var result = (byte[])bytes.Clone();
        var full = result.Length - (result.Length % 4);
        for (var i = 0; i < full; i += 4)
        {
            (result[i], result[i + 2]) = (result[i + 2], result[i]);
            (result[i + 1], result[i + 3]) = (result[i + 3], result[i + 1]);
        }

        return result;
    }

    private static byte[] SwapAdjacent(byte[] bytes)
    {
        var result = (byte[])bytes.Clone();
        for (var i = 0; i + 1 < result.Length; i += 2)
        {
            (result[i], result[i + 1]) = (result[i + 1], result[i]);
        }

        return result;
    }

    private static byte[] DecodeBase64Flexible(string value)
    {
        var clean = value.Trim().Replace("\r", "").Replace("\n", "").Replace(" ", "")
            .Replace('-', '+').Replace('_', '/').TrimEnd('=');
        while (clean.Length % 4 != 0)
        {
            clean += '=';
        }

        return Convert.FromBase64String(clean);
    }

    private static bool LooksLikeUrl(string text) =>
        text.Contains("://", StringComparison.Ordinal);

    private static IReadOnlyDictionary<string, RSA> LoadKeys()
    {
        var asm = typeof(HappCrypt5DirectDecryptor).Assembly;
        using var stream = asm.GetManifestResourceStream("SumraX.Infrastructure.Assets.crypt5-keys.json")
                          ?? throw new InvalidOperationException("crypt5-keys.json embedded resource missing");
        using var doc = JsonDocument.Parse(stream);
        var map = new Dictionary<string, RSA>(StringComparer.Ordinal);
        foreach (var prop in doc.RootElement.EnumerateObject())
        {
            try
            {
                var der = Convert.FromBase64String(prop.Value.GetString() ?? "");
                var rsa = RSA.Create();
                rsa.ImportPkcs8PrivateKey(der, out _);
                map[prop.Name] = rsa;
            }
            catch
            {
                // skip broken entries
            }
        }

        return map;
    }
}