using SumraX.Core.Enums;
using SumraX.Core.Interfaces;
using SumraX.Core.Models;
using SumraX.Infrastructure;
using SumraX.Infrastructure.Data;
using SumraX.Infrastructure.Security;
using SumraX.Infrastructure.Vpn;
using SumraX.Localization;

var root = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), AppPaths.AppFolderName);
AppPaths.OverrideDataRoot(root);
var secure = new DpapiSecureStorage();

if (args.Contains("crypt5"))
{
    var settingsRepo = new JsonSettingsRepository(secure);
    var settings = await settingsRepo.GetAsync();
    var crypt = settings.SubscriptionUrls.FirstOrDefault(u => u.Contains("crypt5", StringComparison.OrdinalIgnoreCase));
    if (string.IsNullOrWhiteSpace(crypt))
    {
        Console.WriteLine("no crypt5 url");
        return;
    }

    var match = System.Text.RegularExpressions.Regex.Match(
        SubscriptionUrlNormalizer.Normalize(crypt),
        @"^(?:happ|sumrax)://crypt5/(.+)$",
        System.Text.RegularExpressions.RegexOptions.IgnoreCase);
    if (!match.Success)
    {
        Console.WriteLine("crypt5 pattern no match");
        return;
    }

    var payload = match.Groups[1].Value;
    if (payload.Contains('#'))
    {
        payload = payload[..payload.IndexOf('#')];
    }
    var asm = typeof(Crypt5LinkDecryptor).Assembly;
  var names = asm.GetManifestResourceNames();
  Console.WriteLine($"resources={string.Join(", ", names.Where(n => n.Contains("crypt", StringComparison.OrdinalIgnoreCase)))}");
    Console.WriteLine($"keys={HappCrypt5Probe.KeyCount} marker={HappCrypt5Probe.TryGetMarker(payload)} layout={HappCrypt5Probe.DescribeLayout(payload)}");
    Console.WriteLine($"payloadLen={payload.Length}");
    Console.WriteLine($"direct={Crypt5LinkDecryptor.TryDecryptPayload(payload, out var d1)} len={(d1 ?? "").Length} stage={HappCrypt5Probe.LastFailStage}");
    Console.WriteLine($"cryptLink={CryptLinkDecryptor.TryDecrypt(crypt, out var d2)} len={(d2 ?? "").Length}");
    return;
}

if (args.Contains("refresh"))
{
    var settingsRepo = new JsonSettingsRepository(secure);
    var serverRepo = new SqliteServerRepository(secure);
    var loc = new LocalizationService();
    var import = new ConfigImportService(loc, settingsRepo, new StubVpn());
    var svc = new SubscriptionRefreshService(settingsRepo, serverRepo, import, loc);
    var settings = await settingsRepo.GetAsync();
    Console.WriteLine($"urls={settings.SubscriptionUrls.Count} lastRefresh={settings.LastSubscriptionRefreshUtc:o}");
    foreach (var url in settings.SubscriptionUrls)
    {
        Console.WriteLine("---");
        var norm = SubscriptionUrlNormalizer.Normalize(url);
        Console.WriteLine($"host={(Uri.TryCreate(norm, UriKind.Absolute, out var u) ? u.Host : norm[..Math.Min(40, norm.Length)])}");
        var res = await svc.RefreshUrlAsync(url);
        Console.WriteLine($"ok={res.Success} +{res.UpdatedServers} -{res.RemovedServers} skip={res.Skipped}");
        foreach (var e in res.Errors)
        {
            Console.WriteLine($"ERR: {e}");
        }
    }

    return;
}

var repo = new SqliteServerRepository(secure);
var all = await repo.GetAllAsync();
Console.WriteLine($"servers: {all.Count}");
Console.WriteLine();

foreach (var p in all.OrderBy(s => s.Name).Take(30))
{
    var sub = string.IsNullOrWhiteSpace(p.SubscriptionUrl) ? "<manual>"
        : p.SubscriptionUrl.Length > 50 ? p.SubscriptionUrl[..50] + "…" : p.SubscriptionUrl;
    Console.WriteLine($"Name={p.Name}");
    Console.WriteLine($"  DisplayName={p.DisplayName}");
    Console.WriteLine($"  CountryCode={p.CountryCode} CountryName={p.CountryName}");
    Console.WriteLine($"  Proto={p.Protocol} Created={p.CreatedAt:u}");
    Console.WriteLine($"  Sub={sub}");
    Console.WriteLine();
}

var tagged = all.Count(s => !string.IsNullOrWhiteSpace(s.SubscriptionUrl));
Console.WriteLine($"tagged={tagged} manual={all.Count - tagged}");

internal sealed class StubVpn : IVpnEngine
{
    public ConnectionState State => ConnectionState.Disconnected;
    public ConnectionStatus CurrentStatus => new();
    public bool IsTunMode => false;
    public event EventHandler<ConnectionStatus>? StatusChanged;
    public Task ConnectAsync(ServerProfile server, CancellationToken cancellationToken = default) => Task.CompletedTask;
    public Task DisconnectAsync(CancellationToken cancellationToken = default) => Task.CompletedTask;
    public Task<bool> IsCoreRunningAsync() => Task.FromResult(false);
}