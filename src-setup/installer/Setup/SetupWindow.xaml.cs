using System.ComponentModel;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Net.Http;
using System.Reflection;
using System.Text.RegularExpressions;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Documents;
using System.Windows.Media;
using System.Windows.Media.Animation;

namespace FileLink.Setup;

/// <summary>
/// The setup wizard. Pages: language, welcome, documents (all four must be accepted), options, progress, done.
/// Everything that decides something (command line, validation, acceptance record, strings) lives in Logic/ and is unit-tested;
/// this file is UI plumbing. Runs without administrator rights; only msiexec is started elevated.
/// </summary>
public partial class SetupWindow : Window
{
    private enum Page { Language, Welcome, Documents, Options, Progress, Done }

    private static readonly (string Key, string File)[] Docs =
    {
        ("doc_eula", "EULA"), ("doc_privacy", "PRIVACY"), ("doc_aup", "ACCEPTABLE_USE"), ("doc_perms", "PERMISSIONS"),
    };

    private readonly Dictionary<string, string> _docText = new();
    private readonly Dictionary<string, CheckBox> _accept = new();
    private readonly string _legalVersion;
    private string _lang;
    private Page _page = Page.Language;
    private SetupOptions _options = SetupOptions.Defaults;
    private bool _installing;
    private int _installExit = -1;
    private string _logPath = "";
    private bool _downloadFailed;
    private string _failDetail = "";
    private TextBox? _folderBox;
    private TextBlock? _folderError;
    private readonly Dictionary<string, CheckBox> _opt = new();

    public SetupWindow()
    {
        InitializeComponent();
        foreach (var (_, file) in Docs) _docText[file] = ReadResource($"legal/{file}.md");
        _legalVersion = ReadResource("legal/VERSION").Trim();
        var ui = CultureInfo.CurrentUICulture.TwoLetterISOLanguageName;
        _lang = Localization.Languages.Any(l => l.Code == ui) ? ui : "en";

        BackBtn.Click += (_, _) => Go(_page - 1);
        NextBtn.Click += async (_, _) => await OnNextAsync();
        CancelBtn.Click += (_, _) => Close();
        Closing += OnClosing;
        Show(Page.Language, animate: false);
    }

    private string T(string key) => Localization.Get(_lang, key);

    private static string ReadResource(string name)
    {
        using var s = Assembly.GetExecutingAssembly().GetManifestResourceStream(name)
            ?? throw new InvalidOperationException("Missing setup resource: " + name);
        using var r = new StreamReader(s);
        return r.ReadToEnd();
    }

    private void OnClosing(object? sender, CancelEventArgs e)
    {
        if (_installing)
        {
            // Never abandon a running Windows Installer transaction from a closing window.
            e.Cancel = true;
            MessageBox.Show(this, T("progress_body"), T("title"), MessageBoxButton.OK, MessageBoxImage.Information);
        }
    }

    // ---------------------------------------------------------------- navigation

    private void Go(Page p) => Show(p, animate: true);

    private async Task OnNextAsync()
    {
        switch (_page)
        {
            case Page.Language: Go(Page.Welcome); break;
            case Page.Welcome: Go(Page.Documents); break;
            case Page.Documents:
                if (_accept.Values.All(c => c.IsChecked == true)) Go(Page.Options);
                break;
            case Page.Options:
                if (!CaptureOptions()) return;
                Go(Page.Progress);
                await InstallAsync();
                break;
            case Page.Done:
                LaunchApp();
                Close();
                break;
        }
    }

    private void Show(Page page, bool animate)
    {
        _page = page;
        FlowDirection = Localization.IsRtl(_lang) ? FlowDirection.RightToLeft : FlowDirection.LeftToRight;
        HeaderText.Text = T("title");
        BackBtn.Content = T("back");
        CancelBtn.Content = T("cancel");
        NextBtn.Content = page switch { Page.Options => T("install"), Page.Done => T("finish"), _ => T("next") };
        BackBtn.Visibility = page is Page.Welcome or Page.Documents or Page.Options ? Visibility.Visible : Visibility.Collapsed;
        CancelBtn.IsEnabled = page != Page.Progress;
        NextBtn.IsEnabled = page != Page.Progress;
        NextBtn.Visibility = page == Page.Progress ? Visibility.Collapsed : Visibility.Visible;
        if (page == Page.Done) CancelBtn.Visibility = Visibility.Collapsed;
        StepBar.Value = (int)page;

        PageHost.Content = page switch
        {
            Page.Language => BuildLanguagePage(),
            Page.Welcome => Title_(T("welcome_title"), T("welcome_body")),
            Page.Documents => BuildDocumentsPage(),
            Page.Options => BuildOptionsPage(),
            Page.Progress => BuildProgressPage(),
            _ => BuildDonePage(),
        };
        if (page == Page.Documents) UpdateNextForDocuments();
        if (animate) PlayEntrance();
    }

    private void PlayEntrance()
    {
        var shift = Localization.IsRtl(_lang) ? -40 : 40;
        PageHost.BeginAnimation(OpacityProperty, new DoubleAnimation(0, 1, TimeSpan.FromMilliseconds(260)));
        PageShift.BeginAnimation(TranslateTransform.XProperty, new DoubleAnimation(shift, 0, TimeSpan.FromMilliseconds(260)) { EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut } });
    }

    // ---------------------------------------------------------------- pages

    private StackPanel Title_(string title, string body)
    {
        var p = new StackPanel();
        p.Children.Add(new TextBlock { Text = title, FontSize = 22, FontWeight = FontWeights.Bold });
        p.Children.Add(new TextBlock { Text = body, Margin = new Thickness(0, 10, 0, 0), TextWrapping = TextWrapping.Wrap, Foreground = new SolidColorBrush(Color.FromRgb(0xB5, 0xB5, 0xBC)), FontSize = 14, LineHeight = 22 });
        return p;
    }

    private UIElement BuildLanguagePage()
    {
        var p = Title_(T("choose_language"), "");
        foreach (var l in Localization.Languages)
        {
            var rb = new RadioButton { Content = l.NativeName, GroupName = "lang", IsChecked = l.Code == _lang, FontSize = 15, Margin = new Thickness(0, 8, 0, 0), Foreground = Brushes.White };
            var code = l.Code;
            rb.Checked += (_, _) => { _lang = code; RefreshChrome(); };
            p.Children.Add(rb);
        }
        return p;
    }

    private void RefreshChrome()
    {
        // language switched on the first page: refresh title and buttons (and RTL) without leaving the page
        FlowDirection = Localization.IsRtl(_lang) ? FlowDirection.RightToLeft : FlowDirection.LeftToRight;
        HeaderText.Text = T("title");
        BackBtn.Content = T("back");
        CancelBtn.Content = T("cancel");
        NextBtn.Content = T("next");
        if (PageHost.Content is StackPanel sp && sp.Children.Count > 0 && sp.Children[0] is TextBlock t) t.Text = T("choose_language");
    }

    private UIElement BuildDocumentsPage()
    {
        var root = new Grid();
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        var head = Title_(T("docs_title"), T("docs_body"));
        root.Children.Add(head);

        var list = new StackPanel();
        _accept.Clear();
        foreach (var (key, file) in Docs)
        {
            var name = T(key);
            list.Children.Add(new TextBlock { Text = name, FontSize = 15, FontWeight = FontWeights.SemiBold, Margin = new Thickness(0, 14, 0, 6) });
            list.Children.Add(BuildDocViewer(_docText[file]));
            var cb = new CheckBox { Content = string.Format(T("accept_doc"), name), Margin = new Thickness(0, 6, 0, 0), Foreground = Brushes.White };
            cb.Checked += (_, _) => UpdateNextForDocuments();
            cb.Unchecked += (_, _) => UpdateNextForDocuments();
            _accept[file] = cb;
            list.Children.Add(cb);
        }
        var scroll = new ScrollViewer { Content = list, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Margin = new Thickness(0, 6, 0, 0) };
        Grid.SetRow(scroll, 1);
        root.Children.Add(scroll);
        return root;
    }

    private static readonly SolidColorBrush Amber = new(Color.FromRgb(0xFF, 0x9F, 0x0A));

    /// <summary>One legal document as formatted text: title, headings, bullets and highlighted [open] items, in a scrollable card.</summary>
    private static UIElement BuildDocViewer(string text)
    {
        var doc = new FlowDocument
        {
            PagePadding = new Thickness(0),
            FontFamily = new FontFamily("Segoe UI"),
            FontSize = 13,
            LineHeight = 20,
            Foreground = new SolidColorBrush(Color.FromRgb(0xD0, 0xD0, 0xD6)),
            FlowDirection = FlowDirection.LeftToRight,
        };
        foreach (var b in LegalText.ForDisplay(LegalText.Parse(text)))
        {
            var p = new Paragraph { Margin = new Thickness(0, 0, 0, 8) };
            switch (b.Kind)
            {
                case LegalBlockKind.Title:
                    p.FontSize = 17;
                    p.FontWeight = FontWeights.Bold;
                    p.Foreground = Brushes.White;
                    p.Margin = new Thickness(0, 0, 0, 10);
                    break;
                case LegalBlockKind.Heading:
                    p.FontSize = 14.5;
                    p.FontWeight = FontWeights.SemiBold;
                    p.Foreground = new SolidColorBrush(Color.FromRgb(0x6C, 0xB0, 0xFF));
                    p.Margin = new Thickness(0, 12, 0, 4);
                    break;
                case LegalBlockKind.Bullet:
                    p.Margin = new Thickness(18, 0, 0, 5);
                    p.TextIndent = -14;
                    p.Inlines.Add(new Run("•  "));
                    break;
                case LegalBlockKind.Numbered:
                    p.Margin = new Thickness(18, 0, 0, 5);
                    p.TextIndent = -16;
                    break;
                case LegalBlockKind.Callout:
                    p.Background = new SolidColorBrush(Color.FromRgb(0x24, 0x2A, 0x38));
                    p.Foreground = new SolidColorBrush(Color.FromRgb(0xE6, 0xEA, 0xF2));
                    p.Padding = new Thickness(10, 8, 10, 8);
                    p.Margin = new Thickness(0, 0, 0, 12);
                    break;
            }
            AddWithHighlights(p, b.Text);
            doc.Blocks.Add(p);
        }
        var box = new RichTextBox
        {
            Document = doc,
            IsReadOnly = true,
            BorderThickness = new Thickness(0),
            Background = Brushes.Transparent,
            Foreground = new SolidColorBrush(Color.FromRgb(0xD0, 0xD0, 0xD6)),
            Padding = new Thickness(14, 10, 14, 10),
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled,
        };
        return new Border
        {
            Height = 180,
            CornerRadius = new CornerRadius(10),
            ClipToBounds = true,
            Background = new SolidColorBrush(Color.FromRgb(0x18, 0x18, 0x1A)),
            BorderBrush = new SolidColorBrush(Color.FromRgb(0x2A, 0x2A, 0x2D)),
            BorderThickness = new Thickness(1),
            Child = box,
        };
    }

    /// <summary>Adds the text to the paragraph; anything in [square brackets] is shown in amber so it stands out.</summary>
    private static void AddWithHighlights(Paragraph p, string text)
    {
        var last = 0;
        foreach (Match m in Regex.Matches(text, @"\[[^\]]{1,120}\]"))
        {
            if (m.Index > last) p.Inlines.Add(new Run(text.Substring(last, m.Index - last)));
            p.Inlines.Add(new Run(m.Value) { Foreground = Amber, FontWeight = FontWeights.SemiBold });
            last = m.Index + m.Length;
        }
        if (last < text.Length) p.Inlines.Add(new Run(text.Substring(last)));
    }

    private void UpdateNextForDocuments()
    {
        if (_page != Page.Documents) return;
        var all = _accept.Count == Docs.Length && _accept.Values.All(c => c.IsChecked == true);
        NextBtn.IsEnabled = all;
        NextBtn.ToolTip = all ? null : T("accept_all_needed");
    }

    private UIElement BuildOptionsPage()
    {
        var p = Title_(T("options_title"), T("opt_admin_note"));
        p.Children.Add(new TextBlock { Text = T("opt_folder"), Margin = new Thickness(0, 14, 0, 4), FontWeight = FontWeights.SemiBold });
        var row = new DockPanel();
        var browse = new Button { Content = T("opt_browse"), Padding = new Thickness(14, 5, 14, 5), Margin = new Thickness(8, 0, 0, 0) };
        DockPanel.SetDock(browse, Dock.Right);
        _folderBox = new TextBox { Text = _options.InstallDir, Padding = new Thickness(6), FlowDirection = FlowDirection.LeftToRight };
        browse.Click += (_, _) =>
        {
            var dlg = new Microsoft.Win32.OpenFolderDialog { InitialDirectory = Directory.Exists(_folderBox.Text) ? _folderBox.Text : null };
            if (dlg.ShowDialog(this) == true) _folderBox.Text = Path.Combine(dlg.FolderName, "FileLink");
        };
        row.Children.Add(browse);
        row.Children.Add(_folderBox);
        p.Children.Add(row);
        _folderError = new TextBlock { Foreground = Brushes.OrangeRed, FontSize = 12, Margin = new Thickness(0, 4, 0, 0), TextWrapping = TextWrapping.Wrap };
        p.Children.Add(_folderError);

        _opt.Clear();
        void Add(string id, string textKey, bool value)
        {
            var cb = new CheckBox { Content = T(textKey), IsChecked = value, Margin = new Thickness(0, 10, 0, 0), Foreground = Brushes.White };
            _opt[id] = cb;
            p.Children.Add(cb);
        }
        Add("desktop", "opt_desktop", _options.DesktopShortcut);
        Add("startmenu", "opt_startmenu", _options.StartMenuShortcut);
        Add("command", "opt_command", _options.RegisterFilelinkCommand);
        Add("cli", "opt_cli", _options.InstallCli);
        Add("startup", "opt_startup", _options.StartWithWindows);
        Add("context", "opt_context", _options.ExplorerContextMenu);
        return p;
    }

    private bool CaptureOptions()
    {
        var problem = InstallDirValidator.Validate(_folderBox?.Text);
        if (_folderError != null) _folderError.Text = problem == null ? "" : string.Format(T("folder_problem"), problem);
        if (problem != null) return false;
        _options = new SetupOptions(
            InstallDirValidator.Normalize(_folderBox!.Text),
            _opt["desktop"].IsChecked == true, _opt["startmenu"].IsChecked == true, _opt["command"].IsChecked == true,
            _opt["startup"].IsChecked == true, _opt["context"].IsChecked == true, _opt["cli"].IsChecked == true);
        return true;
    }

    private StatusUi? _status;

    private sealed record StatusUi(TextBlock Title, TextBlock Body, ProgressBar Bar);

    private UIElement BuildProgressPage()
    {
        var p = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
        var title = new TextBlock { Text = T("progress_title"), FontSize = 22, FontWeight = FontWeights.Bold, HorizontalAlignment = HorizontalAlignment.Center };
        // Honest progress: msiexec runs silently and reports no percentage, so the bar is indeterminate (animated), not a fake percentage.
        var bar = new ProgressBar { IsIndeterminate = true, Height = 6, Margin = new Thickness(40, 24, 40, 12), Foreground = new SolidColorBrush(Color.FromRgb(0x24, 0x83, 0xFF)), Background = new SolidColorBrush(Color.FromRgb(0x2A, 0x2A, 0x2D)), BorderThickness = new Thickness(0) };
        var body = new TextBlock { Text = T("progress_body"), TextWrapping = TextWrapping.Wrap, TextAlignment = TextAlignment.Center, Foreground = new SolidColorBrush(Color.FromRgb(0xB5, 0xB5, 0xBC)) };
        p.Children.Add(title);
        p.Children.Add(bar);
        p.Children.Add(body);
        _status = new StatusUi(title, body, bar);
        return p;
    }

    private UIElement BuildDonePage()
    {
        var outcome = MsiCommandBuilder.Interpret(_installExit);
        var ok = outcome is MsiCommandBuilder.Outcome.Success or MsiCommandBuilder.Outcome.SuccessRebootRequired;
        var title = ok ? T("done_title") : T("err_title");
        var body = _downloadFailed ? string.Format(T("err_download"), _failDetail) : outcome switch
        {
            MsiCommandBuilder.Outcome.Success => T("done_body"),
            MsiCommandBuilder.Outcome.SuccessRebootRequired => T("reboot_needed"),
            MsiCommandBuilder.Outcome.Cancelled => T("err_cancelled"),
            MsiCommandBuilder.Outcome.AnotherInstallRunning => T("err_busy"),
            _ => string.Format(T("err_failed"), _installExit, _logPath),
        };
        var p = Title_(title, body);
        if (!ok) NextBtn.Content = T("finish");
        return p;
    }

    // ---------------------------------------------------------------- install

    private async Task InstallAsync()
    {
        _installing = true;
        _downloadFailed = false;
        string? msi = null;
        try
        {
            msi = await ObtainMsiAsync();
            _logPath = Path.Combine(Path.GetTempPath(), $"FileLink-Setup-{DateTime.Now:yyyyMMdd-HHmmss}.log");
            var acceptedAt = DateTimeOffset.UtcNow;
            var args = MsiCommandBuilder.BuildInstall(msi, _options, _legalVersion, acceptedAt, _logPath);
            var psi = new ProcessStartInfo("msiexec.exe", args) { UseShellExecute = true, Verb = "runas", WindowStyle = ProcessWindowStyle.Hidden };
            try
            {
                using var proc = Process.Start(psi) ?? throw new InvalidOperationException("msiexec did not start");
                await proc.WaitForExitAsync();
                _installExit = proc.ExitCode;
            }
            catch (Win32Exception w) when (w.NativeErrorCode == 1223) { _installExit = 1223; } // UAC prompt declined

            if (MsiCommandBuilder.Interpret(_installExit) is MsiCommandBuilder.Outcome.Success or MsiCommandBuilder.Outcome.SuccessRebootRequired)
            {
                // Local record of what was accepted: version, time, language and a hash of each document's text.
                AcceptanceRecord.Create(_legalVersion, _lang, Assembly.GetExecutingAssembly().GetName().Version?.ToString(3) ?? "0",
                    Docs.Select(d => (d.File, _docText[d.File])), acceptedAt).Save(AcceptanceRecord.DefaultPath());
            }
        }
        catch (Exception ex)
        {
            _installExit = -1;
            // msi is still null only while the package is being obtained: that is a download problem, not an install problem.
            _downloadFailed = msi == null;
            _failDetail = ex.Message;
            if (_logPath.Length == 0) _logPath = ex.Message;
        }
        finally
        {
            _installing = false;
            if (msi != null && msi.StartsWith(Path.GetTempPath(), StringComparison.OrdinalIgnoreCase)) { try { File.Delete(msi); } catch (IOException) { } }
        }
        NextBtn.Visibility = Visibility.Visible;
        NextBtn.IsEnabled = true;
        Show(Page.Done, animate: true);
    }

    /// <summary>
    /// The package (app + command line) as an MSI file: embedded copy, else FileLink.msi next to this exe (offline install),
    /// else downloaded from the FileLink website and verified against the published SHA-256 before it is run.
    /// </summary>
    private async Task<string> ObtainMsiAsync()
    {
        using (var s = Assembly.GetExecutingAssembly().GetManifestResourceStream("FileLink.msi"))
        {
            if (s != null)
            {
                var dir = Path.Combine(Path.GetTempPath(), "FileLinkSetup-" + Guid.NewGuid().ToString("N"));
                Directory.CreateDirectory(dir);
                var path = Path.Combine(dir, "FileLink.msi");
                using var f = File.Create(path);
                await s.CopyToAsync(f);
                return path;
            }
        }
        var beside = Path.Combine(AppContext.BaseDirectory, "FileLink.msi");
        if (File.Exists(beside)) return beside;

        var tmp = Path.Combine(Path.GetTempPath(), "FileLinkSetup-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(tmp);
        var target = Path.Combine(tmp, "FileLink.msi");
        // Each address is tried in turn; the checksum is verified for whichever one answers.
        var failures = new List<string>();
        var downloaded = false;
        foreach (var baseUrl in PackageSource.BaseUrls())
        {
            try
            {
                await DownloadFromAsync(baseUrl, target);
                downloaded = true;
                break;
            }
            catch (Exception ex)
            {
                try { if (File.Exists(target)) File.Delete(target); } catch (IOException) { }
                var host = Uri.TryCreate(baseUrl, UriKind.Absolute, out var u) ? u.Host : baseUrl;
                failures.Add(host + ": " + (ex is HttpRequestException { StatusCode: not null } h ? "HTTP " + (int)h.StatusCode : ex.Message));
            }
        }
        if (!downloaded) throw new InvalidOperationException(string.Join("; ", failures));
        if (_status != null) { _status.Bar.IsIndeterminate = true; _status.Body.Text = T("progress_body"); }
        return target;
    }

    /// <summary>Downloads FileLink.msi from one address into <paramref name="target"/> and checks it against the published SHA-256.</summary>
    private async Task DownloadFromAsync(string baseUrl, string target)
    {
        using var http = new HttpClient { Timeout = TimeSpan.FromMinutes(30) };
        http.DefaultRequestHeaders.UserAgent.ParseAdd("FileLink-Setup");
        var expected = PackageSource.ParseSha256(await http.GetStringAsync(PackageSource.ShaUrl(baseUrl)))
            ?? throw new InvalidOperationException("no checksum is published there");
        using (var resp = await http.GetAsync(PackageSource.MsiUrl(baseUrl), HttpCompletionOption.ResponseHeadersRead))
        {
            resp.EnsureSuccessStatusCode();
            var total = resp.Content.Headers.ContentLength ?? 0;
            await using var src = await resp.Content.ReadAsStreamAsync();
            await using var dst = File.Create(target);
            var buf = new byte[81920];
            long got = 0; int n; var last = 0;
            if (_status != null) _status.Bar.IsIndeterminate = total <= 0;
            while ((n = await src.ReadAsync(buf)) > 0)
            {
                await dst.WriteAsync(buf.AsMemory(0, n));
                got += n;
                if (total > 0 && _status != null)
                {
                    var pct = (int)(got * 100 / total);
                    if (pct != last)
                    {
                        last = pct;
                        _status.Bar.Value = pct;
                        _status.Body.Text = string.Format(T("downloading"), pct);
                    }
                }
            }
        }
        if (!PackageSource.Matches(target, expected))
        {
            try { File.Delete(target); } catch (IOException) { }
            throw new InvalidOperationException("the file did not match its checksum");
        }
    }

    private void LaunchApp()
    {
        if (MsiCommandBuilder.Interpret(_installExit) is not (MsiCommandBuilder.Outcome.Success or MsiCommandBuilder.Outcome.SuccessRebootRequired)) return;
        try { Process.Start(new ProcessStartInfo(Path.Combine(_options.InstallDir, "FileLink.exe")) { UseShellExecute = true }); }
        catch (Exception) { /* the Start Menu entry still works */ }
    }
}
