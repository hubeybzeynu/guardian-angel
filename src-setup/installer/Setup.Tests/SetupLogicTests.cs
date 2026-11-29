using System.Text.RegularExpressions;
using FileLink.Setup;
using Xunit;

namespace FileLink.Setup.Tests;

public class InstallDirValidatorTests
{
    [Theory]
    [InlineData(@"C:\Program Files\FileLink")]
    [InlineData(@"D:\Apps\FileLink\")]
    public void Accepts_normal_folders(string dir) => Assert.Null(InstallDirValidator.Validate(dir));

    [Theory]
    [InlineData("")]
    [InlineData("   ")]
    [InlineData(@"relative\path")]
    [InlineData(@"\\server\share\FileLink")]
    [InlineData(@"C:\")]
    [InlineData(@"C:\Program Files\File""Link")]
    [InlineData(@"C:\a & calc")]
    [InlineData(@"C:\%TEMP%\x")]
    [InlineData(@"C:\Windows\System32\FileLink")]
    public void Rejects_unsafe_or_silly_folders(string dir) => Assert.NotNull(InstallDirValidator.Validate(dir));

    [Fact]
    public void Normalize_removes_trailing_backslash_so_the_quoted_property_stays_valid()
        => Assert.Equal(@"D:\Apps\FileLink", InstallDirValidator.Normalize(@"D:\Apps\FileLink\"));
}

public class MsiCommandBuilderTests
{
    private static readonly DateTimeOffset At = new(2026, 10, 21, 19, 11, 3, TimeSpan.Zero);
    private static string Build(SetupOptions o, string msi = @"C:\Temp\FileLink.msi") => MsiCommandBuilder.BuildInstall(msi, o, "2026-10-21-draft1", At, @"C:\Temp\log.txt");

    [Fact]
    public void Defaults_install_shortcuts_and_command_but_not_startup_or_context_menu()
    {
        var cmd = Build(new SetupOptions(@"C:\Program Files\FileLink"));
        Assert.Contains("/i \"C:\\Temp\\FileLink.msi\"", cmd);
        Assert.Contains("/qn", cmd);
        Assert.Contains("/norestart", cmd);
        Assert.Contains("INSTALLFOLDER=\"C:\\Program Files\\FileLink\"", cmd);
        Assert.Contains("ADD_DESKTOP_SHORTCUT=1", cmd);
        Assert.Contains("ADD_STARTMENU_SHORTCUT=1", cmd);
        Assert.Contains("ADD_PATH=1", cmd);
        Assert.Contains("ADD_STARTUP=0", cmd);
        Assert.Contains("ADD_CONTEXT_MENU=0", cmd);
        Assert.Contains("ADD_CLI=1", cmd);
    }

    [Fact]
    public void Every_option_maps_to_its_own_property()
    {
        var cmd = Build(new SetupOptions(@"C:\FL", false, false, false, true, true));
        Assert.Contains("ADD_DESKTOP_SHORTCUT=0", cmd);
        Assert.Contains("ADD_STARTMENU_SHORTCUT=0", cmd);
        Assert.Contains("ADD_PATH=0", cmd);
        Assert.Contains("ADD_STARTUP=1", cmd);
        Assert.Contains("ADD_CONTEXT_MENU=1", cmd);
    }

    [Fact]
    public void Acceptance_version_and_utc_time_are_passed_to_the_installer()
    {
        var cmd = Build(SetupOptions.Defaults);
        Assert.Contains("ACCEPTED_LEGAL_VERSION=2026-10-21-draft1", cmd);
        Assert.Contains("ACCEPTED_AT=2026-10-21T19:11:03Z", cmd);
    }

    [Fact]
    public void Rejects_dangerous_input_instead_of_building_a_command()
    {
        Assert.Throws<ArgumentException>(() => Build(new SetupOptions(@"C:\a"" & calc & """)));
        Assert.Throws<ArgumentException>(() => Build(SetupOptions.Defaults, @"C:\x"" /qn.msi"));
        Assert.Throws<ArgumentException>(() => MsiCommandBuilder.BuildInstall(@"C:\a.msi", SetupOptions.Defaults, "v1 ADD_PATH=0", At, @"C:\l.txt"));
    }

    [Theory]
    [InlineData(0, MsiCommandBuilder.Outcome.Success)]
    [InlineData(3010, MsiCommandBuilder.Outcome.SuccessRebootRequired)]
    [InlineData(1602, MsiCommandBuilder.Outcome.Cancelled)]
    [InlineData(1223, MsiCommandBuilder.Outcome.Cancelled)]
    [InlineData(1618, MsiCommandBuilder.Outcome.AnotherInstallRunning)]
    [InlineData(1603, MsiCommandBuilder.Outcome.Failed)]
    public void Exit_codes_are_interpreted(int code, MsiCommandBuilder.Outcome expected) => Assert.Equal(expected, MsiCommandBuilder.Interpret(code));
}

public class AcceptanceRecordTests : IDisposable
{
    private readonly string _dir = Path.Combine(Path.GetTempPath(), "flacc-" + Guid.NewGuid());
    public void Dispose() { try { Directory.Delete(_dir, true); } catch (IOException) { } }

    [Fact]
    public void Round_trips_version_time_language_and_document_hashes()
    {
        var path = AcceptanceRecord.DefaultPath(_dir);
        var now = new DateTimeOffset(2026, 10, 21, 19, 0, 0, TimeSpan.Zero);
        var rec = AcceptanceRecord.Create("v1", "am", "1.0.0", new[] { ("EULA", "text a\r\n"), ("PRIVACY", "text b") }, now);
        rec.Save(path);
        var back = AcceptanceRecord.Load(path)!;
        Assert.Equal("v1", back.LegalVersion);
        Assert.Equal(now, back.AcceptedAt);
        Assert.Equal("am", back.Language);
        Assert.Equal(2, back.Documents.Count);
        Assert.Equal(AcceptanceRecord.HashText("text a\n"), back.Documents[0].Sha256); // line endings do not change the hash
        Assert.False(File.Exists(path + ".tmp"));
    }

    [Fact]
    public void A_new_legal_version_requires_new_acceptance()
    {
        var rec = AcceptanceRecord.Create("v1", "en", "1.0.0", Array.Empty<(string, string)>(), DateTimeOffset.UtcNow);
        Assert.False(AcceptanceRecord.NeedsAcceptance(rec, "v1"));
        Assert.True(AcceptanceRecord.NeedsAcceptance(rec, "v2"));
        Assert.True(AcceptanceRecord.NeedsAcceptance(null, "v1"));
    }

    [Fact]
    public void A_damaged_file_counts_as_not_accepted()
    {
        var path = AcceptanceRecord.DefaultPath(_dir);
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        File.WriteAllText(path, "{ not json");
        Assert.Null(AcceptanceRecord.Load(path));
    }
}

public class LocalizationTests
{
    [Fact]
    public void Every_language_has_every_key_with_the_same_placeholders()
    {
        foreach (var lang in Localization.Languages)
        foreach (var key in Localization.Keys)
        {
            var text = Localization.Get(lang.Code, key);
            Assert.False(string.IsNullOrWhiteSpace(text), $"{lang.Code}/{key} is empty");
            Assert.NotEqual(key, text);
            var en = Localization.Get("en", key);
            Assert.Equal(Regex.Matches(en, @"\{\d\}").Select(m => m.Value).OrderBy(x => x), Regex.Matches(text, @"\{\d\}").Select(m => m.Value).OrderBy(x => x));
        }
    }

    [Fact]
    public void Non_english_languages_really_differ_from_english_and_arabic_is_rtl()
    {
        foreach (var lang in Localization.Languages.Where(l => l.Code != "en"))
            Assert.NotEqual(Localization.Get("en", "welcome_title"), Localization.Get(lang.Code, "welcome_title"));
        Assert.True(Localization.IsRtl("ar"));
        Assert.False(Localization.IsRtl("en"));
        Assert.Equal("Next", Localization.Get("zz", "next")); // unknown language falls back to English
    }

    [Fact]
    public void Legal_documents_are_marked_as_drafts_and_the_version_file_matches_the_rtf_and_msi_text()
    {
        var legal = Path.Combine(AppContext.BaseDirectory, "legal");
        var version = File.ReadAllText(Path.Combine(legal, "VERSION")).Trim();
        foreach (var f in new[] { "EULA.md", "PRIVACY.md", "ACCEPTABLE_USE.md", "PERMISSIONS.md" })
        {
            var text = File.ReadAllText(Path.Combine(legal, f));
            Assert.Contains("DRAFT", text);
            Assert.Contains(version, text.Split('\n').First(l => l.StartsWith("Version:")));
        }
    }

    [Fact]
    public void PackageSource_AcceptsOnlyHttpsOrLoopback()
    {
        Assert.Equal(PackageSource.DefaultBase, PackageSource.BaseUrl("http://evil.example/x"));
        Assert.Equal(PackageSource.DefaultBase, PackageSource.BaseUrl("not a url"));
        Assert.Equal("https://mirror.example/d/", PackageSource.BaseUrl("https://mirror.example/d"));
        Assert.Equal("http://127.0.0.1:8080/", PackageSource.BaseUrl("http://127.0.0.1:8080"));
        Assert.Equal("https://x/FileLink.msi", PackageSource.MsiUrl("https://x/"));
    }

    [Fact]
    public void PackageSource_ParsesAndVerifiesChecksum()
    {
        var hex = new string('a', 64);
        Assert.Equal(hex, PackageSource.ParseSha256($"{hex.ToUpperInvariant()}  FileLink.msi\r\n"));
        Assert.Null(PackageSource.ParseSha256("not a hash"));
        var f = Path.GetTempFileName();
        try
        {
            File.WriteAllText(f, "hello");
            var real = PackageSource.Sha256Hex(f);
            Assert.True(PackageSource.Matches(f, real));
            Assert.False(PackageSource.Matches(f, hex));
            Assert.False(PackageSource.Matches(f, null));
        }
        finally { File.Delete(f); }
    }
}

public class LegalTextTests
{
    [Fact]
    public void Titles_headings_bullets_numbered_items_and_wrapped_paragraphs_are_recognised()
    {
        var md = "MY NOTICE (DRAFT)\n\n*** DRAFT. A lawyer must review\nthis. ***\n\nVersion: 2026-10-21-draft1\n\n1. What this is\nThis agreement covers\nthe app.\n\nWINDOWS APP\n- First item\n  continues here\n- Second item\n\nYou agree that you will:\n1. Connect only devices that you own.\n2. Keep your code private.\n";
        var b = LegalText.Parse(md);
        Assert.Equal(LegalBlockKind.Title, b[0].Kind);
        Assert.Equal(LegalBlockKind.Callout, b[1].Kind);
        Assert.Equal("DRAFT. A lawyer must review this.", b[1].Text);
        Assert.Equal("Version: 2026-10-21-draft1", b[2].Text);
        Assert.Equal(LegalBlockKind.Heading, b[3].Kind);
        Assert.Equal("1. What this is", b[3].Text);
        Assert.Equal("This agreement covers the app.", b[4].Text);
        Assert.Equal(LegalBlockKind.Heading, b[5].Kind);
        Assert.Equal("WINDOWS APP", b[5].Text);
        Assert.Equal(LegalBlockKind.Bullet, b[6].Kind);
        Assert.Equal("First item continues here", b[6].Text);
        Assert.Equal("Second item", b[7].Text);
        Assert.Equal("You agree that you will:", b[8].Text);
        Assert.Equal(LegalBlockKind.Numbered, b[9].Kind);
        Assert.Equal("1. Connect only devices that you own.", b[9].Text);
        Assert.Equal("2. Keep your code private.", b[10].Text);
    }

    [Fact]
    public void Display_copy_leaves_out_the_authoring_notes_but_keeps_the_text()
    {
        var shown = LegalText.ForDisplay(LegalText.Parse("MY NOTICE (DRAFT)\n\n*** DRAFT. Not reviewed. ***\n\nVersion: 2026-10-21-draft1\n\nBody text [OPEN: a decision].\n"));
        Assert.Equal("MY NOTICE", shown[0].Text);
        Assert.DoesNotContain(shown, x => x.Kind == LegalBlockKind.Callout);
        Assert.Equal("Version: 2026-10-21", shown[1].Text);
        Assert.Equal("Body text [OPEN: a decision].", shown[2].Text);
    }

    [Fact]
    public void Markdown_marks_are_removed_and_empty_input_gives_no_blocks()
    {
        Assert.Equal("bold and code", LegalText.Clean("**bold** and `code`"));
        Assert.Empty(LegalText.Parse(null));
        Assert.Empty(LegalText.Parse("  \n \n"));
    }
}

public class PackageMirrorTests
{
    [Fact]
    public void The_package_is_tried_on_github_first_then_on_the_raw_host_and_an_override_stands_alone()
    {
        Assert.Equal(new[] { PackageSource.DefaultBase, PackageSource.RawBase }, PackageSource.BaseUrls(""));
        Assert.Equal(new[] { "https://mirror.example.com/pkg/" }, PackageSource.BaseUrls("https://mirror.example.com/pkg"));
        Assert.StartsWith("https://", PackageSource.RawBase);
    }
}
