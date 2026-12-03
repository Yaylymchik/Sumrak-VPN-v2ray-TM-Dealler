using System.Windows;
using SumraX.Core.Interfaces;

namespace SumraX.App.Views;

public partial class NpvsPasswordWindow : Window
{
    private readonly ILocalizationService _loc;

    public string Password { get; private set; } = "";

    public NpvsPasswordWindow(ILocalizationService loc)
    {
        _loc = loc;
        InitializeComponent();
        ApplyLocalization();
        _loc.LanguageChanged += (_, _) => ApplyLocalization();
    }

    private void ApplyLocalization()
    {
        Title = _loc.Get("NpvsPasswordTitle");
        PromptLabel.Text = _loc.Get("NpvsPasswordPrompt");
        CancelButton.Content = _loc.Get("Cancel");
        OkButton.Content = _loc.Get("Import");
    }

    private void Ok_Click(object sender, RoutedEventArgs e)
    {
        Password = PasswordBox.Password;
        DialogResult = true;
        Close();
    }

    private void Cancel_Click(object sender, RoutedEventArgs e)
    {
        DialogResult = false;
        Close();
    }
}