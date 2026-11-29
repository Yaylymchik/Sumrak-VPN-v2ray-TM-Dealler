using System.Security.Cryptography;

namespace SumraX.Infrastructure.Vpn.Npvs;

internal static class NpvsV5Crypto
{
    public static byte[] Sha256(ReadOnlySpan<byte> data)
    {
        return SHA256.HashData(data);
    }

    public static byte[] HkdfSha256(ReadOnlySpan<byte> ikm, ReadOnlySpan<byte> salt, ReadOnlySpan<byte> info, int length)
    {
        return HKDF.DeriveKey(HashAlgorithmName.SHA256, ikm.ToArray(), length, salt.ToArray(), info.ToArray());
    }

    public static byte[] Pbkdf2Sha256(string password, ReadOnlySpan<byte> salt, int iterations)
    {
        return Rfc2898DeriveBytes.Pbkdf2(
            password,
            salt,
            iterations,
            HashAlgorithmName.SHA256,
            32);
    }

    public static byte[] ChaCha20Poly1305Decrypt(
        ReadOnlySpan<byte> key,
        ReadOnlySpan<byte> nonce,
        ReadOnlySpan<byte> cipherTextWithTag,
        ReadOnlySpan<byte> aad)
    {
        var plain = new byte[cipherTextWithTag.Length - 16];
        using var aead = new ChaCha20Poly1305(key);
        aead.Decrypt(nonce, cipherTextWithTag, aad, plain);
        return plain;
    }
}