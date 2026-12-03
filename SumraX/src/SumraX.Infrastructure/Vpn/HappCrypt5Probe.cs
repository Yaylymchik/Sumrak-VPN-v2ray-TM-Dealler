using System.Text;

namespace SumraX.Infrastructure.Vpn;

/// <summary>Diagnostics for crypt5 marker resolution (no payload logging).</summary>
public static class HappCrypt5Probe
{
    public static string? LastFailStage => HappCrypt5DirectDecryptor.LastFailStage;

    public static int KeyCount => HappCrypt5DirectDecryptor.KeyCount;
    public static string? DescribeLayout(string payload)
    {
        if (string.IsNullOrWhiteSpace(payload))
        {
            return null;
        }

        var shuffled = SwapBlockHalves(Encoding.UTF8.GetBytes(payload.Trim()));
        if (shuffled.Length < 12)
        {
            return $"shuffledLen={shuffled.Length}";
        }

        var body = shuffled.AsSpan(4, shuffled.Length - 8).ToArray();
        var preferSalted = body.Length > 12 && !(body[12] >= 48 && body[12] <= 57);
        var head = string.Join(",", body.AsSpan(0, Math.Min(24, body.Length)).ToArray());
        return $"shuffled={shuffled.Length} body={body.Length} head=[{head}] preferSalted={preferSalted}";
    }

    public static string? TryGetMarker(string payload)
    {
        if (string.IsNullOrWhiteSpace(payload))
        {
            return null;
        }

        var shuffled = SwapBlockHalves(Encoding.UTF8.GetBytes(payload.Trim()));
        if (shuffled.Length < 8)
        {
            return null;
        }

        Span<byte> markerBytes = stackalloc byte[8];
        shuffled.AsSpan(0, 4).CopyTo(markerBytes);
        shuffled.AsSpan(shuffled.Length - 4, 4).CopyTo(markerBytes[4..]);
        return Encoding.UTF8.GetString(markerBytes);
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
}