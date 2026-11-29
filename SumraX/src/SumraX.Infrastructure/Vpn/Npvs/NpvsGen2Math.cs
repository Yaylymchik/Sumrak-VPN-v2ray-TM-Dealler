using System.IO.Compression;
using System.Reflection;

namespace SumraX.Infrastructure.Vpn.Npvs;

internal static class NpvsGen2Math
{
    private static readonly int[] ShiftOrder = [0, 5, 10, 15, 4, 9, 14, 3, 8, 13, 2, 7, 12, 1, 6, 11];
    private static byte[]? _tables;
    private const int TableSize = 13 * 57344 + 4096;

    private static int M32(int v) => unchecked((int)((uint)v));

    public static byte[] EnsureTables()
    {
        if (_tables != null)
        {
            return _tables;
        }

        var assembly = typeof(NpvsGen2Math).Assembly;
        var resourceName = assembly.GetManifestResourceNames()
            .FirstOrDefault(n => n.EndsWith("gen2_tables.bin.z", StringComparison.Ordinal))
            ?? throw new InvalidOperationException("gen2_tables.bin.z embedded resource not found");

        using var stream = assembly.GetManifestResourceStream(resourceName)
            ?? throw new InvalidOperationException("gen2_tables.bin.z stream missing");

        using var compressed = new MemoryStream();
        stream.CopyTo(compressed);
        var compressedBytes = compressed.ToArray();

        var outBuf = new byte[TableSize];
        using var deflate = new ZLibStream(new MemoryStream(compressedBytes), CompressionMode.Decompress);
        var totalRead = 0;
        while (totalRead < outBuf.Length)
        {
            var n = deflate.Read(outBuf, totalRead, outBuf.Length - totalRead);
            if (n == 0)
            {
                break;
            }

            totalRead += n;
        }

        if (totalRead != outBuf.Length)
        {
            throw new InvalidOperationException($"gen2 tables size mismatch: {totalRead}");
        }

        _tables = outBuf;
        return _tables;
    }

    public static byte[] Gen2A16(byte[] tables, ReadOnlySpan<byte> salt)
    {
        var state = new int[16];
        for (var i = 0; i < 16; i++)
        {
            state[i] = salt[i];
        }

        for (var b = 0; b < 13; b++)
        {
            var block = tables.AsSpan(b * 57344, 57344).ToArray();
            var reordered = new int[16];
            for (var i = 0; i < 16; i++)
            {
                reordered[i] = state[ShiftOrder[i]];
            }

            Array.Copy(reordered, state, 16);
            for (var j = 0; j < 4; j++)
            {
                Gen2Group(state, block, j);
            }
        }

        var page = tables.AsSpan(13 * 57344, tables.Length - 13 * 57344);
        var result = new byte[16];
        for (var i = 0; i < 16; i++)
        {
            result[i] = page[0x100 * i + state[ShiftOrder[i]]];
        }

        return result;
    }

    private static int Gen2Be32(byte[] block, int off) =>
        ((block[off] & 0xFF) << 24)
        | ((block[off + 1] & 0xFF) << 16)
        | ((block[off + 2] & 0xFF) << 8)
        | (block[off + 3] & 0xFF);

    private static void Gen2Group(int[] state, byte[] block, int j)
    {
        var groupBase = 4 * j;
        var s = new[] { state[groupBase], state[groupBase + 1], state[groupBase + 2], state[groupBase + 3] };
        var base1 = 0x6000 + 0x1000 * j;
        var args1 = new[]
        {
            Gen2Be32(block, base1 + 4 * s[0]),
            Gen2Be32(block, base1 + 0x400 + 4 * s[1]),
            Gen2Be32(block, base1 + 0x800 + 4 * s[2]),
            Gen2Be32(block, base1 + 0xC00 + 4 * s[3]),
        };
        var w1 = Gen2Sub7dc0(block, j, args1[0], args1[1], args1[2], args1[3]);
        for (var k = 0; k < 4; k++)
        {
            state[groupBase + k] = w1[k];
        }

        var base2 = 0xA000 + 0x1000 * j;
        var args2 = new[]
        {
            Gen2Be32(block, base2 + 4 * w1[0]),
            Gen2Be32(block, base2 + 0x400 + 4 * w1[1]),
            Gen2Be32(block, base2 + 0x800 + 4 * w1[2]),
            Gen2Be32(block, base2 + 0xC00 + 4 * w1[3]),
        };
        var w2 = Gen2Sub7dc0(block, j, args2[0], args2[1], args2[2], args2[3]);
        for (var k = 0; k < 4; k++)
        {
            state[groupBase + k] = w2[k];
        }
    }

    private static int Ushr(int v, int bits) => (int)((uint)v >> bits);

    private static int B(byte[] block, int index) => block[index] & 0xFF;

    private static int[] Gen2Sub7dc0(byte[] block, int i, int x3In, int x4In, int x5In, int x6In)
    {
        var x2 = i;
        var x3 = M32(x3In);
        var x4 = M32(x4In);
        var x5 = M32(x5In);
        var x6 = M32(x6In);
        var x8 = M32(x2 + M32(x2 << 1));
        var x12 = M32(Ushr(x3, 0x14));
        var x11 = M32(Ushr(x3, 0x18));
        var x13 = Ushr(x4, 0x18) & 0xF;
        var x14 = M32(Ushr(x5, 0x18));
        var x10 = x6;
        var x9 = M32(x8 << 3);
        x8 = x4;
        x12 = x12 & 0xF0;
        x12 = x12 + x13;
        x13 = M32(Ushr(x5, 0x14));
        var x16 = Ushr(x8, 0x1C);
        x9 = M32(x9);
        x11 = x11 & 0xF0;
        x14 = x14 & 0xF0;
        var x15 = M32(Ushr(x6, 0x18)) & 0xF;
        x13 = x13 & 0xF0;
        var x17 = M32(Ushr(x3, 0x10));
        x9 = x9 << 8;
        x8 = x8 & 0xF;
        x13 = x13 + x15;
        x17 = x17 & 0xF0;
        x11 = x9 + x11;
        x14 = x9 + x14;
        x12 = x9 + x12;
        x16 = B(block, x11 + x16);
        x14 = x14 + Ushr(x10, 28);
        x12 = B(block, x12 + 0x200);
        x13 = x9 + x13;
        var x0 = M32(Ushr(x6, 0x14)) & 0xF;
        x14 = B(block, x14 + 0x100);
        x15 = x9 + (x16 << 4);
        x13 = B(block, x13 + 0x300);
        x12 = x9 + (x12 << 4);
        x16 = M32(Ushr(x4, 0x14)) & 0xF;
        x10 = x10 & 0xF;
        x14 = x15 + x14;
        x15 = M32(Ushr(x5, 0x10));
        x12 = x12 + x13;
        x13 = M32(Ushr(x3, 0xC));
        x14 = B(block, x14 + 0x400);
        x12 = B(block, x12 + 0x500);
        x15 = x15 & 0xF0;
        x16 = x17 + x16;
        x15 = x15 + x0;
        x0 = M32(Ushr(x4, 0x10)) & 0xF;
        x17 = M32(Ushr(x5, 0xC));
        x12 = x12 | (x14 << 4);
        x13 = x13 & 0xF0;
        x14 = M32(Ushr(x6, 0x10)) & 0xF;
        x13 = x13 + x0;
        x17 = x17 & 0xF0;
        x16 = x9 + x16;
        var out0 = (x12 & 0xFF) & 0xFF;
        x13 = x9 + x13;
        x12 = x17 + x14;
        x14 = B(block, x16 + 0x600);
        x13 = B(block, x13 + 0x800);
        x15 = x9 + x15;
        x12 = x9 + x12;
        x15 = B(block, x15 + 0x700);
        x16 = M32(Ushr(x5, 8));
        x12 = B(block, x12 + 0x900);
        x14 = x9 + (x14 << 4);
        x13 = x9 + (x13 << 4);
        x0 = M32(Ushr(x6, 0xC)) & 0xF;
        x17 = M32(Ushr(x3, 8));
        x14 = x14 + x15;
        x12 = x13 + x12;
        x13 = x16 & 0xF0;
        x14 = B(block, x14 + 0xA00);
        x12 = B(block, x12 + 0xB00);
        x15 = M32(Ushr(x3, 4));
        x13 = x13 + x0;
        x0 = M32(Ushr(x4, 8)) & 0xF;
        x16 = M32(Ushr(x4, 0xC)) & 0xF;
        x12 = x12 | (x14 << 4);
        x14 = x15 & 0xF0;
        x17 = x17 & 0xF0;
        x14 = x14 + x0;
        x15 = x9 + 0xC00;
        x0 = M32(Ushr(x5, 4));
        x17 = x15 + x17;
        var out1 = (x12 & 0xFF) & 0xFF;
        x12 = M32(Ushr(x6, 8)) & 0xF;
        x16 = B(block, x17 + x16);
        x14 = x9 + x14;
        x17 = x0 & 0xF0;
        x14 = B(block, x14 + 0xE00);
        x12 = x17 + x12;
        x13 = x15 + x13;
        x12 = x9 + x12;
        x13 = B(block, x13 + 0x100);
        x15 = x9 + (x16 << 4);
        x12 = B(block, x12 + 0xF00);
        x14 = x9 + (x14 << 4);
        x16 = 0x1000;
        x13 = x15 + x13;
        x17 = M32(Ushr(x6, 4)) & 0xF;
        x0 = x5 & 0xF0;
        x12 = x14 + x12;
        x14 = 0x1100;
        x13 = B(block, x13 + x16);
        x12 = B(block, x12 + x14);
        x14 = 0x1200;
        x15 = M32(Ushr(x4, 4)) & 0xF;
        x16 = x3 & 0xF0;
        x17 = x0 + x17;
        x14 = x9 + x14;
        x12 = x12 | (x13 << 4);
        x13 = (x3 & 0xF) << 4;
        x16 = x14 + x16;
        var out2 = (x12 & 0xFF) & 0xFF;
        x8 = x13 + x8;
        x12 = x14 + x17;
        x14 = (x5 & 0xF) << 4;
        x13 = B(block, x16 + x15);
        x8 = x9 + x8;
        x15 = 0x1400;
        x12 = B(block, x12 + 0x100);
        x8 = B(block, x8 + x15);
        x10 = x14 + x10;
        x14 = 0x1500;
        x10 = x9 + x10;
        x13 = x9 + (x13 << 4);
        x10 = B(block, x10 + x14);
        x8 = x9 + (x8 << 4);
        x9 = x13 + x12;
        x12 = 0x1600;
        x8 = x8 + x10;
        x10 = 0x1700;
        x9 = B(block, x9 + x12);
        x8 = B(block, x8 + x10);
        x8 = x8 | (x9 << 4);
        var out3 = (x8 & 0xFF) & 0xFF;
        return [out0, out1, out2, out3];
    }
}