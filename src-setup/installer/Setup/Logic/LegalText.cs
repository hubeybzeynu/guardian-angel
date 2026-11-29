// Turns the legal documents (plain text with a little markdown) into readable blocks for the setup wizard:
// a title, headings, paragraphs (hard-wrapped lines joined), bullet points and a highlighted note box.
// Pure logic, unit-tested; the WPF drawing of the blocks lives in SetupWindow.
using System.Text.RegularExpressions;

namespace FileLink.Setup;

public enum LegalBlockKind { Title, Heading, Paragraph, Bullet, Numbered, Callout }

public sealed record LegalBlock(LegalBlockKind Kind, string Text);

public static class LegalText
{
    private static readonly Regex Numbered = new(@"^\d{1,2}\.\s+\S.{0,70}$", RegexOptions.Compiled);
    private static readonly Regex BulletLine = new(@"^\s*(?:[-•]|\*(?!\*))\s+(.*)$", RegexOptions.Compiled);
    private static readonly Regex NumberedItem = new(@"^\d{1,2}\.\s+\S", RegexOptions.Compiled);
    private static readonly Regex Spaces = new(@"\s+", RegexOptions.Compiled);

    /// <summary>Removes markdown emphasis marks and collapses runs of white space.</summary>
    public static string Clean(string? s)
    {
        if (string.IsNullOrEmpty(s)) return "";
        var t = s.Replace("***", "").Replace("**", "").Replace("__", "").Replace("`", "");
        return Spaces.Replace(t, " ").Trim();
    }

    public static IReadOnlyList<LegalBlock> Parse(string? text)
    {
        var blocks = new List<LegalBlock>();
        if (string.IsNullOrWhiteSpace(text)) return blocks;

        var para = new List<string>();
        var afterBullet = false;

        void Flush()
        {
            if (para.Count == 0) return;
            var raw = string.Join(" ", para);
            para.Clear();
            var cleaned = Clean(raw);
            if (cleaned.Length == 0) return;
            var callout = raw.TrimStart().StartsWith("***", StringComparison.Ordinal);
            blocks.Add(new LegalBlock(callout ? LegalBlockKind.Callout : LegalBlockKind.Paragraph, cleaned));
        }

        foreach (var rawLine in text.Replace("\r\n", "\n").Replace('\r', '\n').Split('\n'))
        {
            var line = rawLine.TrimEnd();
            var t = line.Trim();
            if (t.Length == 0) { Flush(); afterBullet = false; continue; }

            if (t.StartsWith("#", StringComparison.Ordinal))
            {
                Flush(); afterBullet = false;
                blocks.Add(new LegalBlock(LegalBlockKind.Heading, Clean(t.TrimStart('#'))));
                continue;
            }
            if (blocks.Count == 0 && para.Count == 0 && t.Any(char.IsLetter) && !t.Any(char.IsLower))
            {
                blocks.Add(new LegalBlock(LegalBlockKind.Title, Clean(t)));
                continue;
            }
            if (para.Count == 0 && !afterBullet && Numbered.IsMatch(t) && !t.EndsWith('.') && !t.EndsWith(':'))
            {
                blocks.Add(new LegalBlock(LegalBlockKind.Heading, Clean(t)));
                continue;
            }
            if (para.Count == 0 && t.Length <= 40 && t.Any(char.IsLetter) && !t.Any(char.IsLower) && !t.EndsWith('.'))
            {
                // a short ALL-CAPS line inside the text is a sub-heading
                blocks.Add(new LegalBlock(LegalBlockKind.Heading, Clean(t)));
                afterBullet = false;
                continue;
            }
            if (NumberedItem.IsMatch(t))
            {
                // an item of a numbered list (a short numbered line on its own was already taken as a heading above)
                Flush();
                blocks.Add(new LegalBlock(LegalBlockKind.Numbered, Clean(t)));
                afterBullet = true;
                continue;
            }
            var bullet = BulletLine.Match(line);
            if (bullet.Success)
            {
                Flush();
                blocks.Add(new LegalBlock(LegalBlockKind.Bullet, Clean(bullet.Groups[1].Value)));
                afterBullet = true;
                continue;
            }
            if (afterBullet && para.Count == 0 && blocks.Count > 0)
            {
                // a wrapped continuation line of the bullet above
                var last = blocks[blocks.Count - 1];
                blocks[blocks.Count - 1] = last with { Text = Clean(last.Text + " " + t) };
                continue;
            }
            para.Add(t);
        }
        Flush();
        return blocks;
    }

    /// <summary>
    /// What the wizard shows: the authoring notes meant for the person who publishes the text (a "DRAFT..." note box and a
    /// "(DRAFT)" suffix on the title) are left out of the on-screen copy. The text that is accepted and hashed is unchanged.
    /// </summary>
    public static IReadOnlyList<LegalBlock> ForDisplay(IEnumerable<LegalBlock> blocks)
    {
        var shown = new List<LegalBlock>();
        foreach (var b in blocks)
        {
            if (b.Kind == LegalBlockKind.Callout && b.Text.StartsWith("DRAFT", StringComparison.OrdinalIgnoreCase)) continue;
            var text = Regex.Replace(b.Text, @"\s*\(DRAFT\)", "", RegexOptions.IgnoreCase);
            text = Regex.Replace(text, @"-draft\d*", "", RegexOptions.IgnoreCase);
            shown.Add(b with { Text = Spaces.Replace(text, " ").Trim() });
        }
        return shown;
    }
}
