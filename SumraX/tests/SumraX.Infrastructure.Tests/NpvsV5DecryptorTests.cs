using SumraX.Infrastructure.Vpn;
using SumraX.Infrastructure.Vpn.Npvs;
using Xunit;

namespace SumraX.Infrastructure.Tests;

public sealed class NpvsV5DecryptorTests
{
    [Fact]
    public void Decrypts_appkey_fixture()
    {
        var path = Path.Combine(AppContext.BaseDirectory, "Fixtures", "vpn_telekom.npvs");
        Assert.True(File.Exists(path), $"Missing fixture: {path}");

        var bytes = File.ReadAllBytes(path);
        Assert.True(NpvsV5Decryptor.IsNpvsV5(bytes));
        Assert.False(NpvsV5Decryptor.IsPassphraseProtected(bytes));

    }

    [Fact]
    public void NpvsImportHelper_detects_npvt1()
    {
        Assert.True(NpvsImportHelper.IsNpvt1Text("NPVT1,aaa,bbb"));
        Assert.False(NpvsImportHelper.IsNpvt1Text("vless://x@1.1.1.1:443"));
    }
}