using System.Text.RegularExpressions;
using SumraX.Core.Models;

namespace SumraX.App;

/// <summary>City / country labels for home server rows (mockup layout).</summary>
public static class ServerLocationLabels
{
    private static readonly HashSet<string> Iso2 = new(StringComparer.OrdinalIgnoreCase)
    {
        "DE", "FI", "NL", "CH", "PL", "SE", "GB", "UK", "US", "FR", "RU", "UA", "KZ", "TR", "JP", "SG", "HK", "IT", "ES", "CA", "AU", "AE", "IN", "BR", "KR", "TW", "LV", "LT", "EE", "CZ", "AT", "BE", "NO", "DK", "IE", "PT", "RO", "BG", "HU", "SK", "GR", "IL", "MX", "AR", "CL", "ID", "MY", "TH", "VN", "PH"
    };

    private static readonly Dictionary<string, string> CountryNamesRu = new(StringComparer.OrdinalIgnoreCase)
    {
        ["DE"] = "Германия",
        ["FI"] = "Финляндия",
        ["NL"] = "Нидерланды",
        ["CH"] = "Швейцария",
        ["PL"] = "Польша",
        ["SE"] = "Швеция",
        ["GB"] = "Великобритания",
        ["UK"] = "Великобритания",
        ["US"] = "США",
        ["FR"] = "Франция",
        ["RU"] = "Россия",
        ["UA"] = "Украина",
        ["KZ"] = "Казахстан",
        ["TR"] = "Турция",
        ["JP"] = "Япония",
        ["SG"] = "Сингапур",
        ["HK"] = "Гонконг",
        ["IT"] = "Италия",
        ["ES"] = "Испания",
        ["CA"] = "Канада",
        ["AU"] = "Австралия",
        ["LV"] = "Латвия",
        ["LT"] = "Литва",
        ["EE"] = "Эстония",
        ["CZ"] = "Чехия",
        ["AT"] = "Австрия",
        ["BE"] = "Бельгия",
        ["NO"] = "Норвегия",
        ["DK"] = "Дания",
        ["IE"] = "Ирландия",
        ["PT"] = "Португалия",
        ["RO"] = "Румыния",
        ["BG"] = "Болгария",
        ["HU"] = "Венгрия",
        ["SK"] = "Словакия",
        ["GR"] = "Греция",
        ["IL"] = "Израиль",
        ["MX"] = "Мексика",
        ["KR"] = "Корея",
        ["TW"] = "Тайвань",
        ["IN"] = "Индия",
        ["BR"] = "Бразилия",
        ["AE"] = "ОАЭ",
    };

    private static readonly Regex IsoToken = new(@"\b([A-Z]{2})\b", RegexOptions.Compiled);
    private static readonly Regex RegionSuffix = new(@"(?:^|[-_/])([A-Z]{2})(?:$|[-_/])", RegexOptions.Compiled | RegexOptions.IgnoreCase);
    private static readonly Regex HandleRegex = new(@"^@(\S+)", RegexOptions.Compiled);
    private static readonly Regex LeadingEmoji = new(@"^[\p{So}\p{Cs}\uFE0F\s]+", RegexOptions.Compiled);
    private static readonly Regex TechnicalNoise = new(@"\[\d*\s*ms[^\]]*\]|\[[^\]]*\]|\b\d+\s*ms\b", RegexOptions.Compiled | RegexOptions.IgnoreCase);
    private static readonly Regex BracketNoise = new(@"[\[\]]+", RegexOptions.Compiled);

    public static string EffectiveCountryCode(ServerProfile profile)
    {
        var stored = NormalizeCode(profile.CountryCode);
        if (stored != null)
        {
            return stored;
        }

        foreach (var source in new[] { profile.Name, profile.DisplayName, profile.Address, profile.Host })
        {
            var fromText = GuessCodeFromText(source);
            if (fromText != null)
            {
                return fromText;
            }
        }

        return "UN";
    }

    public static (string City, string Country) FromProfile(ServerProfile profile)
    {
        var code = EffectiveCountryCode(profile);
        var country = ResolveCountryLabel(profile, code);
        var city = ExtractCityTitle(profile, code, country);
        return (city, country);
    }

    /// <summary>Primary server row title (prefer localized country over raw ISO codes).</summary>
    public static string ListPrimaryTitle(ServerProfile profile)
    {
        var (city, country) = FromProfile(profile);
        var title = NormalizeTitle(city);
        var countryTitle = NormalizeTitle(country);

        if (LooksLikeNoiseTitle(title) || IsWeakTitle(title) || IsIsoOnly(title))
        {
            var code = EffectiveCountryCode(profile);
            if (!IsWeakTitle(countryTitle) && !IsIsoOnly(countryTitle))
            {
                return countryTitle;
            }

            return CountryNamesRu.TryGetValue(code, out var localized) ? localized : code == "UN" ? "—" : code;
        }

        if (string.Equals(title, countryTitle, StringComparison.OrdinalIgnoreCase))
        {
            return countryTitle;
        }

        return title;
    }

    public static string ConnectionSubtitle(ServerProfile? profile)
    {
        if (profile == null)
        {
            return string.Empty;
        }

        var code = EffectiveCountryCode(profile);
        var (city, country) = FromProfile(profile);
        var title = NormalizeTitle(city);
        var countryTitle = NormalizeTitle(country);

        if (LooksLikeNoiseTitle(title))
        {
            title = string.Empty;
        }

        if (IsWeakTitle(title) || string.Equals(title, countryTitle, StringComparison.OrdinalIgnoreCase))
        {
            title = countryTitle;
        }

        if (IsWeakTitle(title) || string.Equals(title, code, StringComparison.OrdinalIgnoreCase))
        {
            title = CountryNamesRu.TryGetValue(code, out var localized) ? localized : code;
        }

        if (IsWeakTitle(title))
        {
            title = "—";
        }

        if (code == "UN")
        {
            return title;
        }

        return $"{title} • {code}";
    }

    private static string NormalizeTitle(string? value)
    {
        if (string.IsNullOrWhiteSpace(value))
        {
            return string.Empty;
        }

        return LeadingEmoji.Replace(value.Trim(), string.Empty).Trim();
    }

    private static string ExtractCityTitle(ServerProfile profile, string code, string countryLabel)
    {
        var raw = FirstMeaningful(profile.DisplayName, profile.Name);
        raw = SanitizeRaw(LeadingEmoji.Replace(raw, string.Empty).Trim());
        if (raw.Length == 0)
        {
            return countryLabel;
        }

        if (raw.Contains(',', StringComparison.Ordinal))
        {
            var p = raw.Split(',', 2, StringSplitOptions.TrimEntries);
            if (p[0].Length > 0 && !IsIsoOnly(p[0]))
            {
                return Truncate(p[0]);
            }
        }

        if (raw.Contains('|', StringComparison.Ordinal))
        {
            foreach (var part in raw.Split('|', StringSplitOptions.TrimEntries))
            {
                if (IsGoodCityPart(part, code, countryLabel))
                {
                    return Truncate(CleanPart(part));
                }
            }
        }

        var handle = HandleRegex.Match(raw);
        if (handle.Success)
        {
            return Truncate(handle.Groups[1].Value);
        }

        var tokens = Regex.Split(raw, @"[\s\-_/]+")
            .Select(static t => t.Trim())
            .Where(static t => t.Length > 0)
            .ToList();

        var meaningful = tokens
            .Where(t => IsGoodCityPart(t, code, countryLabel))
            .ToList();

        if (meaningful.Count > 0)
        {
            return Truncate(string.Join(' ', meaningful));
        }

        if (IsIsoOnly(raw) || tokens.All(t => Iso2.Contains(t)))
        {
            return countryLabel;
        }

        var fallback = Truncate(CleanPart(raw));
        return IsIsoOnly(fallback) ? countryLabel : fallback;
    }

    private static bool IsGoodCityPart(string part, string code, string countryLabel)
    {
        var p = CleanPart(part);
        if (p.Length == 0)
        {
            return false;
        }

        if (p.StartsWith('@'))
        {
            return p.Length > 1;
        }

        if (IsIsoOnly(p))
        {
            return false;
        }

        if (string.Equals(p, code, StringComparison.OrdinalIgnoreCase))
        {
            return false;
        }

        if (string.Equals(p, countryLabel, StringComparison.OrdinalIgnoreCase))
        {
            return false;
        }

        return !LooksTechnical(p);
    }

    private static string ResolveCountryLabel(ServerProfile profile, string code)
    {
        var name = profile.CountryName?.Trim() ?? string.Empty;
        if (name.Length == 2 && Iso2.Contains(name))
        {
            return CountryNamesRu.TryGetValue(name, out var shortRu) ? shortRu : name;
        }

        if (name.Length > 0 && !name.Equals("Unknown", StringComparison.OrdinalIgnoreCase) &&
            !name.Equals("UN", StringComparison.OrdinalIgnoreCase))
        {
            return name;
        }

        if (CountryNamesRu.TryGetValue(code, out var ru))
        {
            return ru;
        }

        return code == "UN" ? "—" : code;
    }

    private static string? GuessCodeFromText(string? text)
    {
        if (string.IsNullOrWhiteSpace(text))
        {
            return null;
        }

        var upper = text.ToUpperInvariant();
        foreach (Match m in RegionSuffix.Matches(upper))
        {
            var c = m.Groups[1].Value;
            if (Iso2.Contains(c))
            {
                return c == "UK" ? "GB" : c;
            }
        }

        foreach (Match m in IsoToken.Matches(upper))
        {
            var c = m.Groups[1].Value;
            if (Iso2.Contains(c))
            {
                return c == "UK" ? "GB" : c;
            }
        }

        if (upper.Contains("РОССИ", StringComparison.Ordinal) || upper.Contains("RUSSIA", StringComparison.Ordinal))
        {
            return "RU";
        }

        if (upper.Contains("GERMAN", StringComparison.Ordinal) || upper.Contains("ГЕРМАН", StringComparison.Ordinal))
        {
            return "DE";
        }

        if (upper.Contains("UNITED STATES", StringComparison.Ordinal) || upper.Contains("США", StringComparison.Ordinal))
        {
            return "US";
        }

        return null;
    }

    private static string? NormalizeCode(string? code)
    {
        var c = code?.Trim().ToUpperInvariant() ?? string.Empty;
        if (c.Length != 2 || c == "UN")
        {
            return null;
        }

        return c == "UK" ? "GB" : c;
    }

    private static string FirstMeaningful(string? a, string? b)
    {
        foreach (var s in new[] { a, b })
        {
            if (!string.IsNullOrWhiteSpace(s))
            {
                return s.Trim();
            }
        }

        return string.Empty;
    }

    private static string CleanPart(string part) => part.Trim().TrimStart('@');

    private static bool IsIsoOnly(string value)
    {
        var t = value.Trim();
        return t.Length == 2 && Iso2.Contains(t);
    }

    private static bool IsWeakTitle(string value) =>
        value.Length == 0 || IsIsoOnly(value) || value == "—";

    private static bool LooksTechnical(string part)
    {
        var lower = part.ToLowerInvariant();
        return lower.Contains('[') ||
               lower.Contains(']') ||
               lower.Contains("ms", StringComparison.Ordinal) ||
               lower.Contains("unv", StringComparison.Ordinal) ||
               lower.Contains("vless", StringComparison.Ordinal) ||
               lower.Contains("vmess", StringComparison.Ordinal) ||
               lower.Contains("trojan", StringComparison.Ordinal) ||
               lower.Contains("shadowsocks", StringComparison.Ordinal) ||
               lower.Contains("://", StringComparison.Ordinal);
    }

    private static bool LooksLikeNoiseTitle(string value) =>
        value.Contains('[') || value.Contains(']') || Regex.IsMatch(value, @"\d+\s*ms", RegexOptions.IgnoreCase);

    private static string SanitizeRaw(string raw)
    {
        raw = TechnicalNoise.Replace(raw, " ");
        raw = Regex.Replace(raw, @"\d+\s*ms\b", " ", RegexOptions.IgnoreCase);
        raw = Regex.Replace(raw, @"\[+", " ");
        raw = Regex.Replace(raw, @"\]+", " ");
        raw = Regex.Replace(raw, @"\bunv\b", " ", RegexOptions.IgnoreCase);
        raw = BracketNoise.Replace(raw, " ");
        raw = Regex.Replace(raw, @"\s+", " ").Trim();
        return raw;
    }

    private static string Truncate(string value) =>
        value.Length > 42 ? value[..42] : value;
}