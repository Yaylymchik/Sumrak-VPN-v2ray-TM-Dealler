using System.Text.Json;

namespace SumraX.Infrastructure.Vpn.Npvs;

internal static class NpvsV5ShareLinkMapper
{
    public static string? LinkFromConfig(JsonElement cfg)
    {
        if (cfg.ValueKind != JsonValueKind.Object)
        {
            return null;
        }

        var remarks = cfg.TryGetProperty("name", out var nameEl) && nameEl.GetString() is { } n && n.Length > 0
            ? n
            : cfg.TryGetProperty("remarks", out var remEl) && remEl.GetString() is { } r && r.Length > 0
                ? r
                : "NPVS";

        if (!cfg.TryGetProperty("v2rayProfile", out var profile) || profile.ValueKind != JsonValueKind.Object)
        {
            return null;
        }

        if (!profile.TryGetProperty("v2rayJson", out var v2rayJson))
        {
            return null;
        }

        if (v2rayJson.ValueKind == JsonValueKind.Object)
        {
            if (v2rayJson.TryGetProperty("outbounds", out var outbounds) && outbounds.ValueKind == JsonValueKind.Array)
            {
                foreach (var ob in outbounds.EnumerateArray())
                {
                    var link = OutboundToLink(ob, remarks);
                    if (link != null)
                    {
                        return link;
                    }
                }
            }
        }

        return null;
    }

    private static string? OutboundToLink(JsonElement outbound, string remark)
    {
        var proto = outbound.TryGetProperty("protocol", out var protoEl)
            ? protoEl.GetString()?.ToLowerInvariant() ?? ""
            : "";
        var settings = outbound.TryGetProperty("settings", out var setEl) && setEl.ValueKind == JsonValueKind.Object
            ? setEl
            : default;
        var stream = outbound.TryGetProperty("streamSettings", out var streamEl) && streamEl.ValueKind == JsonValueKind.Object
            ? streamEl
            : default;

        var network = stream.ValueKind == JsonValueKind.Object && stream.TryGetProperty("network", out var netEl)
            ? netEl.GetString() ?? "tcp"
            : "tcp";
        var security = stream.ValueKind == JsonValueKind.Object && stream.TryGetProperty("security", out var secEl)
            ? secEl.GetString() ?? "none"
            : "none";

        var q = new Dictionary<string, string>(StringComparer.Ordinal)
        {
            ["type"] = network,
            ["security"] = security,
        };
        if (stream.ValueKind == JsonValueKind.Object)
        {
            ApplyStreamExtras(stream, network, security, q);
        }

        switch (proto)
        {
            case "vless":
                if (settings.ValueKind != JsonValueKind.Object
                    || !settings.TryGetProperty("vnext", out var vnext)
                    || vnext.ValueKind != JsonValueKind.Array
                    || vnext.GetArrayLength() == 0)
                {
                    return null;
                }

                var vn = vnext[0];
                var host = vn.TryGetProperty("address", out var addrEl) ? addrEl.GetString() : null;
                if (string.IsNullOrEmpty(host))
                {
                    return null;
                }

                var port = vn.TryGetProperty("port", out var portEl) ? portEl.GetInt32() : 0;
                if (!vn.TryGetProperty("users", out var users) || users.ValueKind != JsonValueKind.Array || users.GetArrayLength() == 0)
                {
                    return null;
                }

                var user = users[0];
                var uuid = user.TryGetProperty("id", out var idEl) ? idEl.GetString() ?? "" : "";
                q["encryption"] = "none";
                if (user.TryGetProperty("flow", out var flowEl))
                {
                    var flow = flowEl.GetString();
                    if (!string.IsNullOrWhiteSpace(flow))
                    {
                        q["flow"] = flow;
                    }
                }

                return $"vless://{uuid}@{host}:{port}?{EncodeQuery(q)}#{EncodeFrag(remark)}";
            case "trojan":
                if (settings.ValueKind != JsonValueKind.Object
                    || !settings.TryGetProperty("servers", out var servers)
                    || servers.ValueKind != JsonValueKind.Array
                    || servers.GetArrayLength() == 0)
                {
                    return null;
                }

                var srv = servers[0];
                var thost = srv.TryGetProperty("address", out var taddr) ? taddr.GetString() : null;
                if (string.IsNullOrEmpty(thost))
                {
                    return null;
                }

                var tport = srv.TryGetProperty("port", out var tportEl) ? tportEl.GetInt32() : 0;
                var password = srv.TryGetProperty("password", out var passEl) ? passEl.GetString() ?? "" : "";
                return $"trojan://{password}@{thost}:{tport}?{EncodeQuery(q)}#{EncodeFrag(remark)}";
            default:
                return null;
        }
    }

    private static void ApplyStreamExtras(JsonElement stream, string network, string security, Dictionary<string, string> q)
    {
        switch (network)
        {
            case "ws":
            case "xhttp":
            case "httpupgrade":
                JsonElement set = default;
                if (stream.TryGetProperty(network + "Settings", out var ns))
                {
                    set = ns;
                }
                else if (stream.TryGetProperty("wsSettings", out var ws))
                {
                    set = ws;
                }
                else if (stream.TryGetProperty("xhttpSettings", out var xh))
                {
                    set = xh;
                }

                if (set.ValueKind == JsonValueKind.Object)
                {
                    if (set.TryGetProperty("path", out var pathEl))
                    {
                        var path = pathEl.GetString();
                        if (!string.IsNullOrWhiteSpace(path))
                        {
                            q["path"] = path;
                        }
                    }

                    string? hostHeader = null;
                    if (set.TryGetProperty("headers", out var headers)
                        && headers.ValueKind == JsonValueKind.Object
                        && headers.TryGetProperty("Host", out var hostEl))
                    {
                        hostHeader = hostEl.GetString();
                    }
                    else if (set.TryGetProperty("host", out var hostProp))
                    {
                        hostHeader = hostProp.GetString();
                    }

                    if (!string.IsNullOrWhiteSpace(hostHeader))
                    {
                        q["host"] = hostHeader;
                    }

                    if (set.TryGetProperty("mode", out var modeEl))
                    {
                        var mode = modeEl.GetString();
                        if (!string.IsNullOrWhiteSpace(mode))
                        {
                            q["mode"] = mode;
                        }
                    }
                }

                break;
        }

        if (security == "tls")
        {
            if (stream.TryGetProperty("tlsSettings", out var tls) && tls.ValueKind == JsonValueKind.Object)
            {
                if (tls.TryGetProperty("serverName", out var sniEl))
                {
                    var sni = sniEl.GetString();
                    if (!string.IsNullOrWhiteSpace(sni))
                    {
                        q["sni"] = sni;
                    }
                }

                if (tls.TryGetProperty("fingerprint", out var fpEl))
                {
                    var fp = fpEl.GetString();
                    if (!string.IsNullOrWhiteSpace(fp))
                    {
                        q["fp"] = fp;
                    }
                }

                if (tls.TryGetProperty("allowInsecure", out var insecureEl) && insecureEl.ValueKind == JsonValueKind.True)
                {
                    q["allowInsecure"] = "1";
                }
            }
        }
        else if (security == "reality")
        {
            if (stream.TryGetProperty("realitySettings", out var re) && re.ValueKind == JsonValueKind.Object)
            {
                if (re.TryGetProperty("serverName", out var sniEl))
                {
                    var sni = sniEl.GetString();
                    if (!string.IsNullOrWhiteSpace(sni))
                    {
                        q["sni"] = sni;
                    }
                }

                if (re.TryGetProperty("fingerprint", out var fpEl))
                {
                    var fp = fpEl.GetString();
                    if (!string.IsNullOrWhiteSpace(fp))
                    {
                        q["fp"] = fp;
                    }
                }

                if (re.TryGetProperty("publicKey", out var pkEl))
                {
                    var pk = pkEl.GetString();
                    if (!string.IsNullOrWhiteSpace(pk))
                    {
                        q["pbk"] = pk;
                    }
                }

                if (re.TryGetProperty("shortId", out var sidEl))
                {
                    var sid = sidEl.GetString();
                    if (!string.IsNullOrWhiteSpace(sid))
                    {
                        q["sid"] = sid;
                    }
                }

                if (re.TryGetProperty("spiderX", out var spxEl))
                {
                    var spx = spxEl.GetString();
                    if (!string.IsNullOrWhiteSpace(spx))
                    {
                        q["spx"] = spx;
                    }
                }
            }
        }

        if (stream.TryGetProperty("finalmask", out var fm))
        {
            if (fm.ValueKind is JsonValueKind.Object or JsonValueKind.String)
            {
                q["finalmask"] = fm.GetRawText();
            }
        }
    }

    private static string EncodeQuery(Dictionary<string, string> q) =>
        string.Join("&", q.Select(kv => $"{kv.Key}={Uri.EscapeDataString(kv.Value)}"));

    private static string EncodeFrag(string s) => Uri.EscapeDataString(s);
}