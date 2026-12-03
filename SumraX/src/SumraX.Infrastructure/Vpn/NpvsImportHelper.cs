using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using SumraX.Infrastructure.Vpn.Npvs;

namespace SumraX.Infrastructure.Vpn;

/// <summary>Extracts share links from open NPV Tunnel / NPVO1 exports.</summary>
public static class NpvsImportHelper
{
    private static readonly Regex ShareLinkRegex = new(
        @"(vmess|vless|trojan|trojan-go|ss|ssr|hysteria2?|hy2|socks5?|socks|tuic|wireguard|wg)://[^\s""'<>]+",
        RegexOptions.IgnoreCase | RegexOptions.Compiled);

    private static readonly Regex Npvs1Regex = new(
        @"npvs1:([A-Za-z0-9+/=_-]+)",
        RegexOptions.IgnoreCase | RegexOptions.Compiled);

    public static bool IsNpvt1Text(string raw)
    {
        var head = raw.TrimStart();
        return head.StartsWith("NPVT1", StringComparison.OrdinalIgnoreCase)
            || head.StartsWith("NPVTSUB1", StringComparison.OrdinalIgnoreCase);
    }

    public static bool IsLikelyEncryptedEnvelope(string raw)
    {
        var head = raw.TrimStart();
        if (head.StartsWith("NPVT1", StringComparison.OrdinalIgnoreCase)) return true;
        if (head.StartsWith("NPVTSUB1", StringComparison.OrdinalIgnoreCase)) return true;
        return head.StartsWith("NPVS", StringComparison.OrdinalIgnoreCase)
            && !head.StartsWith("NPVO1", StringComparison.OrdinalIgnoreCase)
            && !raw.Contains("://", StringComparison.Ordinal);
    }

    public static string? UnwrapEncryptedText(string raw, string password = "")
    {
        var trimmed = raw.Trim();
        if (string.IsNullOrEmpty(trimmed) || IsNpvt1Text(trimmed))
        {
            return null;
        }

        var bytes = Encoding.UTF8.GetBytes(trimmed);
        if (NpvsV5Decryptor.IsNpvsV5(bytes))
        {
            return NpvsV5Decryptor.DecryptToImportPayload(bytes, password);
        }

        try
        {
            var padded = trimmed.PadRight(trimmed.Length + (4 - trimmed.Length % 4) % 4, '=');
            var decoded = Convert.FromBase64String(padded);
            if (NpvsV5Decryptor.IsNpvsV5(decoded))
            {
                return NpvsV5Decryptor.DecryptToImportPayload(decoded, password);
            }
        }
        catch
        {
            // not base64 npvs
        }

        return null;
    }

    public static string? UnwrapToShareLinks(string raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return null;

        var links = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        Collect(links, raw);
        var nested = raw;
        for (var i = 0; i < 4; i++)
        {
            if (nested.Contains("://", StringComparison.Ordinal)) break;
            var decoded = SubscriptionContentDecoder.TryDecodeBase64Once(nested, out var once)
                ? once
                : nested;
            if (string.IsNullOrWhiteSpace(decoded) || decoded == nested) break;
            Collect(links, decoded);
            nested = decoded;
        }

        return links.Count > 0 ? string.Join('\n', links) : null;
    }

    private static void Collect(HashSet<string> links, string text)
    {
        foreach (Match m in ShareLinkRegex.Matches(text))
        {
            links.Add(m.Value.Trim());
        }

        foreach (Match m in Npvs1Regex.Matches(text))
        {
            var decoded = TryDecodeNpvs1(m.Groups[1].Value);
            if (decoded != null) Collect(links, decoded);
        }

        var trimmed = text.Trim();
        if (trimmed.StartsWith('{') || trimmed.StartsWith('['))
        {
            try
            {
                using var doc = JsonDocument.Parse(trimmed);
                WalkJson(links, doc.RootElement);
            }
            catch (JsonException)
            {
                // not JSON
            }
        }

        if (text.Contains("NPVO1", StringComparison.OrdinalIgnoreCase))
        {
            var idx = text.IndexOf('{');
            if (idx >= 0)
            {
                try
                {
                    using var doc = JsonDocument.Parse(text[idx..]);
                    WalkJson(links, doc.RootElement);
                }
                catch (JsonException)
                {
                    // ignore
                }
            }
        }
    }

    private static void WalkJson(HashSet<string> links, JsonElement el)
    {
        switch (el.ValueKind)
        {
            case JsonValueKind.Object:
                foreach (var prop in el.EnumerateObject())
                {
                    if (prop.Name is "link" or "url" or "uri" or "shareLink" or "share_link" or "config"
                        && prop.Value.ValueKind == JsonValueKind.String)
                    {
                        Collect(links, prop.Value.GetString() ?? "");
                    }
                    else
                    {
                        WalkJson(links, prop.Value);
                    }
                }
                break;
            case JsonValueKind.Array:
                foreach (var item in el.EnumerateArray())
                {
                    WalkJson(links, item);
                }
                break;
            case JsonValueKind.String:
                var s = el.GetString();
                if (!string.IsNullOrWhiteSpace(s) && s.Contains("://", StringComparison.Ordinal))
                {
                    Collect(links, s);
                }
                break;
        }
    }

    private static string? TryDecodeNpvs1(string token)
    {
        try
        {
            var padded = token.PadRight(token.Length + (4 - token.Length % 4) % 4, '=');
            var bytes = Convert.FromBase64String(padded);
            return Encoding.UTF8.GetString(bytes);
        }
        catch
        {
            return null;
        }
    }
}