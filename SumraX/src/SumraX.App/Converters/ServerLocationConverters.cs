using System.Globalization;
using System.Windows.Data;
using SumraX.App;
using SumraX.Core.Models;

namespace SumraX.App.Converters;

public sealed class ServerCityConverter : IValueConverter
{
    public object Convert(object value, Type targetType, object parameter, CultureInfo culture) =>
        value is ServerProfile p ? ServerLocationLabels.ListPrimaryTitle(p) : string.Empty;

    public object ConvertBack(object value, Type targetType, object parameter, CultureInfo culture) =>
        throw new NotSupportedException();
}

public sealed class ServerCountrySubtitleConverter : IValueConverter
{
    public object Convert(object value, Type targetType, object parameter, CultureInfo culture)
    {
        if (value is not ServerProfile p)
        {
            return string.Empty;
        }

        var (city, country) = ServerLocationLabels.FromProfile(p);
        if (string.Equals(city, country, StringComparison.OrdinalIgnoreCase))
        {
            var code = ServerLocationLabels.EffectiveCountryCode(p);
            return code == "UN" ? country : code;
        }

        return country;
    }

    public object ConvertBack(object value, Type targetType, object parameter, CultureInfo culture) =>
        throw new NotSupportedException();
}

public sealed class ServerProtocolShortConverter : IValueConverter
{
    public object Convert(object value, Type targetType, object parameter, CultureInfo culture)
    {
        if (value is not ServerProfile profile)
        {
            return string.Empty;
        }

        var full = ServerProtocolFormatter.Format(profile);
        var proto = full.Split('/', StringSplitOptions.TrimEntries | StringSplitOptions.RemoveEmptyEntries).FirstOrDefault();
        return proto?.ToUpperInvariant() ?? full;
    }

    public object ConvertBack(object value, Type targetType, object parameter, CultureInfo culture) =>
        throw new NotSupportedException();
}