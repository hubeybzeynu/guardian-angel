// What the person chose in the wizard, and the validation of the install folder. No UI types: unit-tested.
using System.IO;

namespace FileLink.Setup;

public sealed record SetupOptions(
    string InstallDir,
    bool DesktopShortcut = true,
    bool StartMenuShortcut = true,
    bool RegisterFilelinkCommand = true,   // PATH entry (Win+R "filelink" works through App Paths either way)
    bool StartWithWindows = false,
    bool ExplorerContextMenu = false,
    bool InstallCli = true)             // the "filelinkcli" command line, installed next to the app
{
    public static string DefaultInstallDir =>
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "FileLink");

    public static SetupOptions Defaults => new(DefaultInstallDir);
}

public static class InstallDirValidator
{
    /// <summary>Returns null when the folder is acceptable, else a plain-English problem.</summary>
    public static string? Validate(string? dir)
    {
        if (string.IsNullOrWhiteSpace(dir)) return "Choose a folder.";
        dir = dir.Trim();
        if (dir.IndexOfAny(new[] { '"', '<', '>', '|', '*', '?', '%', '&', '^', ';' }) >= 0 || dir.Any(char.IsControl))
            return "The folder name contains characters that are not allowed.";
        if (!Path.IsPathFullyQualified(dir) || dir.StartsWith(@"\\", StringComparison.Ordinal))
            return "Use a full local path such as C:\\Program Files\\FileLink (network paths are not supported).";
        string full;
        try { full = Path.GetFullPath(dir).TrimEnd('\\', '/'); }
        catch (Exception) { return "That folder path is not valid."; }
        var root = Path.GetPathRoot(full)?.TrimEnd('\\', '/') ?? "";
        if (string.Equals(full, root, StringComparison.OrdinalIgnoreCase)) return "Choose a folder, not the root of a drive.";
        var windows = Environment.GetFolderPath(Environment.SpecialFolder.Windows).TrimEnd('\\', '/');
        if (!string.IsNullOrEmpty(windows) && (string.Equals(full, windows, StringComparison.OrdinalIgnoreCase) || full.StartsWith(windows + "\\", StringComparison.OrdinalIgnoreCase)))
            return "Do not install into the Windows folder.";
        return null;
    }

    /// <summary>Normalised form passed to Windows Installer (no trailing backslash).</summary>
    public static string Normalize(string dir) => Path.GetFullPath(dir.Trim()).TrimEnd('\\', '/');
}
