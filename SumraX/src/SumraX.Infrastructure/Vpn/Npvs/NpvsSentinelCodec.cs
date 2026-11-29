namespace SumraX.Infrastructure.Vpn.Npvs;

internal static class NpvsSentinelCodec
{
    private const string Prefix = "npvs1:";
    private const string Alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/=_-";

    public static string DecodeSentinels(string s)
    {
        if (!s.Contains(Prefix, StringComparison.Ordinal))
        {
            return s;
        }

        var outBuilder = new System.Text.StringBuilder();
        var rest = s;
        while (rest.Contains(Prefix, StringComparison.Ordinal))
        {
            var idx = rest.IndexOf(Prefix, StringComparison.Ordinal);
            outBuilder.Append(rest.AsSpan(0, idx));
            rest = rest[(idx + Prefix.Length)..];
            var j = 0;
            while (j < rest.Length && Alphabet.Contains(rest[j]))
            {
                j++;
            }

            var tok = rest[..j];
            rest = rest[j..];
            var dec = DecodeSentinelToken(tok);
            outBuilder.Append(dec ?? $"{Prefix}{tok}");
        }

        outBuilder.Append(rest);
        return outBuilder.ToString();
    }

    private static string? DecodeSentinelToken(string tok)
    {
        foreach (var pad in new[] { "", "=", "==", "===" })
        {
            var t = tok + pad;
            try
            {
                var bytes = Convert.FromBase64String(t);
                return System.Text.Encoding.UTF8.GetString(bytes);
            }
            catch (FormatException)
            {
                // try URL-safe variant below
            }

            try
            {
                var bytes = Convert.FromBase64String(t.Replace('-', '+').Replace('_', '/'));
                return System.Text.Encoding.UTF8.GetString(bytes);
            }
            catch (FormatException)
            {
                // next padding
            }
        }

        return null;
    }
}