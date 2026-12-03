using System.Windows;
using System.Windows.Controls;

namespace SumraX.App.Views.Controls;

public partial class SegmentedModeSwitch : UserControl
{
    public static readonly DependencyProperty IsTunModeProperty =
        DependencyProperty.Register(nameof(IsTunMode), typeof(bool), typeof(SegmentedModeSwitch),
            new FrameworkPropertyMetadata(false, FrameworkPropertyMetadataOptions.BindsTwoWayByDefault, OnModeChanged));

    public static readonly DependencyProperty LeftLabelProperty =
        DependencyProperty.Register(nameof(LeftLabel), typeof(string), typeof(SegmentedModeSwitch), new PropertyMetadata("Proxy"));

    public static readonly DependencyProperty RightLabelProperty =
        DependencyProperty.Register(nameof(RightLabel), typeof(string), typeof(SegmentedModeSwitch), new PropertyMetadata("TUN"));

    public SegmentedModeSwitch()
    {
        InitializeComponent();
        Loaded += (_, _) => UpdateVisual(IsTunMode);
    }

    public bool IsTunMode
    {
        get => (bool)GetValue(IsTunModeProperty);
        set => SetValue(IsTunModeProperty, value);
    }

    public string LeftLabel
    {
        get => (string)GetValue(LeftLabelProperty);
        set => SetValue(LeftLabelProperty, value);
    }

    public string RightLabel
    {
        get => (string)GetValue(RightLabelProperty);
        set => SetValue(RightLabelProperty, value);
    }

    private void OnProxyClick(object sender, RoutedEventArgs e) => IsTunMode = false;

    private void OnTunClick(object sender, RoutedEventArgs e) => IsTunMode = true;

    private static void OnModeChanged(DependencyObject d, DependencyPropertyChangedEventArgs e)
    {
        if (d is SegmentedModeSwitch sw && e.NewValue is bool tun)
        {
            sw.UpdateVisual(tun);
        }
    }

    private void UpdateVisual(bool tun)
    {
        if (Highlight == null)
        {
            return;
        }

        Grid.SetColumn(Highlight, tun ? 1 : 0);

        var accent = (System.Windows.Media.Brush)FindResource("NeonBlueBrush");
        var muted = (System.Windows.Media.Brush)FindResource("TextSecondaryBrush");
        ProxyText.Foreground = tun ? muted : accent;
        ProxyText.FontWeight = tun ? FontWeights.SemiBold : FontWeights.Bold;
        TunText.Foreground = tun ? accent : muted;
        TunText.FontWeight = tun ? FontWeights.Bold : FontWeights.SemiBold;
    }
}