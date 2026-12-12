package com.filelink.app

import android.util.Base64
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

/** The shells a PC terminal can speak. CMD and PowerShell ship with Windows; Python and Node.js are installed on request. */
enum class Shell(val id: String, val label: String, val prompt: String) {
    CMD("cmd", "CMD", "#"),
    POWERSHELL("powershell", "PowerShell", "PS>"),
    PYTHON("python", "Python", ">>>"),
    NODE("node", "Node.js", ">");
    companion object { fun of(id: String) = values().firstOrNull { it.id == id } ?: CMD }
}

/** A command may keep running for a long time (a dev server): follow it for up to an hour. */
const val LIVE_MS = 3_600_000L

class ShellOutcome(val missing: String? = null, val cwd: String? = null)

private fun d(s: String) = s.replace('§', '$')
private fun b64u8(s: String) = Base64.encodeToString(s.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
private fun psCommand(script: String) =
    "powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -EncodedCommand " + Base64.encodeToString(script.toByteArray(Charsets.UTF_16LE), Base64.NO_WRAP)

private val PS_HEAD = d("""§ErrorActionPreference='Continue';§ProgressPreference='SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12
§env:Path=[Environment]::GetEnvironmentVariable('Path','Machine')+';'+[Environment]::GetEnvironmentVariable('Path','User')
[Console]::OutputEncoding=[Text.Encoding]::UTF8
§env:FORCE_COLOR='1';§env:PYTHONIOENCODING='utf-8';§env:PYTHONUNBUFFERED='1'
§E=[char]27
function FLFind(§n){ Get-Command §n -CommandType Application -EA SilentlyContinue | Where-Object { §_.Source -notmatch 'WindowsApps' } | Select-Object -First 1 }
function FLRed(§t){ §E+'[31m'+§t+§E+'[0m' }
""")

private const val PY_WRAP = "import os,ast,sys;sys.stdout.reconfigure(encoding='utf-8');s=os.environ['FL_CODE'];t=ast.parse(s);l=t.body.pop() if t.body and isinstance(t.body[-1],ast.Expr) else None;g={'__name__':'__main__'};exec(compile(t,'<fl>','exec'),g);r=eval(compile(ast.Expression(l.value),'<fl>','eval'),g) if l else None;print(repr(r)) if r is not None else 0"
private const val NODE_WRAP = "const u=require('util');try{const r=(0,eval)(process.env.FL_CODE);if(r!==undefined)console.log(u.inspect(r,{colors:true,depth:3}))}catch(e){console.error(e&&e.stack?e.stack:String(e))}"

private fun nativeRun(exe: String, flag: String, wrap: String): String = d("""
§env:FL_CODE=§code
§w=[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('${b64u8(wrap)}'))
& §exe.Source $flag §w 2>&1 | ForEach-Object { if(§_ -is [Management.Automation.ErrorRecord]){ FLRed §_.ToString() } else { §_ } }
""")

/** Builds the one command line the PC's agent runs for [line] in [shell]. */
fun shellCommand(shell: Shell, line: String, cwd: String): String {
    if (shell == Shell.CMD) return line
    val dec = d("§code=[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('${b64u8(line)}'))\n")
    val cd = if (cwd.isBlank()) "" else d("Set-Location -LiteralPath '${cwd.replace("'", "''")}' -EA SilentlyContinue\n")
    val body = when (shell) {
        Shell.POWERSHELL -> d("""§prev=§null
try { & { Invoke-Expression §code } *>&1 | ForEach-Object {
  if(§_ -is [Management.Automation.ErrorRecord]){ FLRed (§_ | Out-String).TrimEnd() }
  elseif(§_ -is [Management.Automation.WarningRecord]){ §E+'[33mWARNING: '+§_.Message+§E+'[0m' }
  elseif(§_ -is [Management.Automation.VerboseRecord]){ §E+'[36mVERBOSE: '+§_.Message+§E+'[0m' }
  elseif(§_ -is [Management.Automation.InformationRecord]){ §_.MessageData.ToString() }
  else { §_ } } | Out-String -Stream } catch { FLRed §_.Exception.Message }
'__FLCWD__'+(Get-Location).Path
""")
        Shell.PYTHON -> d("""§exe=FLFind 'python'; if(-not §exe){ §exe=FLFind 'py' }
if(-not §exe){ '__FLMISSING__python'; exit 0 }
""") + nativeRun("§exe", "-c", PY_WRAP)
        else -> d("""§exe=FLFind 'node'
if(-not §exe){ '__FLMISSING__node'; exit 0 }
""") + nativeRun("§exe", "-e", NODE_WRAP)
    }
    return psCommand(PS_HEAD + cd + dec + body)
}

/** Installs Python or Node.js for the signed-in user with PowerShell: winget first, then a direct download. */
fun installCommand(which: String): String {
    val script = if (which == "python") d("""
Write-Output 'Installing Python (this can take a minute)...'
if(Get-Command winget -EA SilentlyContinue){ winget install -e --id Python.Python.3.12 --scope user --silent --accept-package-agreements --accept-source-agreements 2>&1 | Out-String -Stream }
§env:Path=[Environment]::GetEnvironmentVariable('Path','Machine')+';'+[Environment]::GetEnvironmentVariable('Path','User')
if(-not (FLFind 'python')){
  Write-Output 'Downloading the installer from python.org...'
  §f=Join-Path §env:TEMP 'python-setup.exe'
  Invoke-WebRequest 'https://www.python.org/ftp/python/3.12.8/python-3.12.8-amd64.exe' -OutFile §f -UseBasicParsing
  Start-Process -Wait -FilePath §f -ArgumentList '/quiet','InstallAllUsers=0','PrependPath=1','Include_test=0'
  §env:Path=[Environment]::GetEnvironmentVariable('Path','Machine')+';'+[Environment]::GetEnvironmentVariable('Path','User')
}
if(FLFind 'python'){ Write-Output '__FLINSTALLED__' } else { FLRed 'Python could not be installed.' }
""") else d("""
Write-Output 'Installing Node.js (this can take a minute)...'
if(Get-Command winget -EA SilentlyContinue){ winget install -e --id OpenJS.NodeJS.LTS --silent --accept-package-agreements --accept-source-agreements 2>&1 | Out-String -Stream }
§env:Path=[Environment]::GetEnvironmentVariable('Path','Machine')+';'+[Environment]::GetEnvironmentVariable('Path','User')
if(-not (FLFind 'node')){
  Write-Output 'Downloading Node.js from nodejs.org...'
  §z=Join-Path §env:TEMP 'node.zip'; §dir=Join-Path §env:LOCALAPPDATA 'FileLink\node'
  Invoke-WebRequest 'https://nodejs.org/dist/v22.12.0/node-v22.12.0-win-x64.zip' -OutFile §z -UseBasicParsing
  New-Item -ItemType Directory -Force -Path §dir | Out-Null
  Expand-Archive -Force -Path §z -DestinationPath §dir
  §bin=Join-Path §dir 'node-v22.12.0-win-x64'
  §u=[Environment]::GetEnvironmentVariable('Path','User'); [Environment]::SetEnvironmentVariable('Path',(§u+';'+§bin),'User')
  §env:Path=[Environment]::GetEnvironmentVariable('Path','Machine')+';'+[Environment]::GetEnvironmentVariable('Path','User')
}
if(FLFind 'node'){ Write-Output '__FLINSTALLED__' } else { FLRed 'Node.js could not be installed.' }
""")
    return psCommand(PS_HEAD + script)
}

/** Runs one terminal line. CMD and PowerShell keep their working folder between lines. */
suspend fun Api.runShell(s: RoomSession, deviceId: String, shell: Shell, line: String, cwd: String, onCall: (String) -> Unit = {}, onLine: (String) -> Unit): ShellOutcome {
    var missing: String? = null
    var newCwd: String? = null
    if (shell == Shell.CMD) {
        val low = line.trim().lowercase()
        val isCd = low.startsWith("cd ") || low == "cd" || Regex("^[a-zA-Z]:$").matches(low)
        val pre = if (cwd.isBlank()) "" else "cd /d \"$cwd\" 2>nul && "
        val got = mutableListOf<String>()
        exec(s, deviceId, if (isCd) "$pre$line && cd" else "$pre$line", LIVE_MS, onCall) { chunk ->
            chunk.split("\n").forEach { raw -> val l = raw.trimEnd('\r', ' '); got.add(l); if (!isCd) onLine(l) }
        }
        if (isCd) {
            val last = got.lastOrNull { it.isNotBlank() }
            if (last != null && Regex("^[a-zA-Z]:\\\\.*").containsMatchIn(last)) newCwd = last else got.forEach { onLine(it) }
        }
        return ShellOutcome(null, newCwd)
    }
    exec(s, deviceId, shellCommand(shell, line, cwd), LIVE_MS, onCall) { chunk ->
        chunk.split("\n").forEach { raw ->
            val l = raw.trimEnd('\r', ' ')
            when {
                l.startsWith("__FLMISSING__") -> missing = l.removePrefix("__FLMISSING__")
                l.startsWith("__FLCWD__") -> newCwd = l.removePrefix("__FLCWD__").ifBlank { null }
                else -> onLine(l)
            }
        }
    }
    return ShellOutcome(missing, newCwd)
}

suspend fun Api.installRuntime(s: RoomSession, deviceId: String, which: String, onLine: (String) -> Unit): Boolean {
    var ok = false
    exec(s, deviceId, installCommand(which), 600_000L) { chunk ->
        chunk.split("\n").forEach { raw ->
            val l = raw.trimEnd('\r', ' ')
            if (l.contains("__FLINSTALLED__")) ok = true else if (l.isNotBlank()) onLine(l)
        }
    }
    return ok
}

// ───────────────────────── Alerts and questions ─────────────────────────

/** How a message is shown on the PC. */
enum class AlertMode { OK, YESNO, TEXT }

/** PowerShell that shows the message in front of everything (info, warning, error or question icon) and prints RESULT:… or ANSWER:… */
fun alertScript(title: String, content: String, kind: String, mode: AlertMode, yesCommand: String = ""): String {
    val t = title.take(120).replace("'", "''"); val c = content.take(500).replace("'", "''")
    if (mode == AlertMode.TEXT) return d("""Add-Type -AssemblyName System.Windows.Forms, System.Drawing
§f=New-Object Windows.Forms.Form; §f.Text='$t'; §f.TopMost=§true; §f.StartPosition='CenterScreen'; §f.FormBorderStyle='FixedDialog'; §f.MaximizeBox=§false; §f.MinimizeBox=§false; §f.ClientSize=New-Object Drawing.Size(420,170)
§l=New-Object Windows.Forms.Label; §l.Text='$c'; §l.SetBounds(12,10,396,60)
§x=New-Object Windows.Forms.TextBox; §x.SetBounds(12,80,396,24)
§ok=New-Object Windows.Forms.Button; §ok.Text='Send'; §ok.SetBounds(238,124,80,30); §ok.DialogResult='OK'
§no=New-Object Windows.Forms.Button; §no.Text='Cancel'; §no.SetBounds(328,124,80,30); §no.DialogResult='Cancel'
§f.Controls.AddRange(@(§l,§x,§ok,§no)); §f.AcceptButton=§ok; §f.CancelButton=§no; §f.Add_Shown({§f.Activate();§x.Focus()})
if(§f.ShowDialog() -eq 'OK'){ Write-Output ('ANSWER:'+§x.Text) } else { Write-Output 'ANSWER:' }""")
    val icon = when (kind) { "error" -> 0x10; "warning" -> 0x30; "question" -> 0x20; else -> 0x40 }
    val flags = icon or (if (mode == AlertMode.YESNO) 4 else 0) or 0x10000 or 0x40000
    val yes = if (mode == AlertMode.YESNO && yesCommand.isNotBlank()) d("if(§ans -eq 'Yes'){ Invoke-Expression '${yesCommand.trim().take(600).replace("'", "''")}' }") else ""
    // WTSSendMessage reaches the screen in front of someone (the active console session), even when the agent runs in another account.
    return d("""Add-Type -TypeDefinition 'using System;using System.Runtime.InteropServices;public class FLMsg{[DllImport("user32.dll",CharSet=CharSet.Unicode)]public static extern int MessageBoxW(IntPtr h,string a,string b,uint c);[DllImport("kernel32.dll")]public static extern uint WTSGetActiveConsoleSessionId();[DllImport("wtsapi32.dll",CharSet=CharSet.Unicode)]public static extern bool WTSSendMessageW(IntPtr s,int i,string t,int tl,string m,int ml,uint st,int to,out int r,bool w);}'
§r=0;§done=§false;§t='$t';§m='$c'
try{§sid=[FLMsg]::WTSGetActiveConsoleSessionId();§me=(Get-Process -Id §PID).SessionId
if(§sid -ne 0xFFFFFFFF -and §sid -ne §me){ if([FLMsg]::WTSSendMessageW([IntPtr]::Zero,[int]§sid,§t,§t.Length*2,§m,§m.Length*2,$flags,0,[ref]§r,§true)){§done=§true} }}catch{}
if(-not §done){ §r=[FLMsg]::MessageBoxW([IntPtr]::Zero,§m,§t,$flags) }
§ans=if(§r -eq 6){'Yes'}elseif(§r -eq 7){'No'}else{'OK'}
$yes
Write-Output ('RESULT:'+§ans)""")
}

/**
 * Shows a message on a PC and returns what the person answered ("OK", "Yes", "No", or typed text).
 * A plain alert is started in the background and returns at once; questions wait for the answer.
 */
suspend fun Api.showOnPc(s: RoomSession, deviceId: String, title: String, text: String, kind: String, mode: AlertMode, yesCommand: String = ""): String {
    val script = alertScript(title, text, kind, mode, yesCommand)
    if (mode == AlertMode.OK) {
        // Hand the box to its own hidden process so the command finishes immediately and nothing waits on OK.
        val outer = d("§s=[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('${b64u8(script)}'))\nStart-Process powershell -WindowStyle Hidden -ArgumentList '-NoProfile','-ExecutionPolicy','Bypass','-EncodedCommand',[Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes(§s))\nWrite-Output 'STARTED'")
        val buf = StringBuilder()
        exec(s, deviceId, psCommand(outer), 60_000L) { buf.append(it) }
        if (!buf.contains("STARTED")) throw ApiException("The PC did not confirm the alert", 500)
        return "OK"
    }
    val buf = StringBuilder()
    exec(s, deviceId, psCommand(script), 300_000L) { buf.append(it).append('\n') }
    Regex("ANSWER:(.*)").find(buf)?.let { return it.groupValues[1].trim() }
    Regex("RESULT:(\\w+)").find(buf)?.let { return it.groupValues[1] }
    return "no answer"
}

// ───────────────────────── Colored output ─────────────────────────

private val ANSI16 = arrayOf(
    0xFF1E1E1E, 0xFFE5534B, 0xFF57AB5A, 0xFFC69026, 0xFF4C8DFF, 0xFFB083F0, 0xFF39C5CF, 0xFFBFC6CE,
    0xFF6E7681, 0xFFFF7B72, 0xFF7EE787, 0xFFE3B341, 0xFF79C0FF, 0xFFD2A8FF, 0xFF56D4DD, 0xFFFFFFFF,
).map { Color(it) }

private fun cube(v: Int): Int = if (v == 0) 0 else 55 + v * 40

private fun color256(n: Int): Color = when {
    n < 16 -> ANSI16[n]
    n < 232 -> { val i = n - 16; Color(cube(i / 36), cube(i / 6 % 6), cube(i % 6)) }
    else -> { val g = 8 + (n - 232) * 10; Color(g, g, g) }
}

private fun readable(c: Color, dark: Boolean): Color {
    val l = c.red * 0.299f + c.green * 0.587f + c.blue * 0.114f
    return if (!dark && l > 0.8f) Color(0xFF3B4048) else if (dark && l < 0.15f) Color(0xFFBFC6CE) else c
}

/** Turns text with ANSI color codes into styled text, keeping the colors the PC's program printed. */
fun ansiString(text: String, base: Color, dark: Boolean = true): AnnotatedString = buildAnnotatedString {
    var fg: Color? = null; var bold = false
    val re = Regex("\u001B\\[([0-9;?]*)([A-Za-z])")
    var last = 0
    fun put(s: String) {
        if (s.isEmpty()) return
        // Keep program colors readable on the current theme (white on light / black on dark would vanish).
        val shown = fg?.let { c -> readable(c, dark) }
        val st = SpanStyle(color = shown ?: base, fontWeight = if (bold) FontWeight.Bold else null)
        withStyle(st) { append(s) }
    }
    for (m in re.findAll(text)) {
        put(text.substring(last, m.range.first)); last = m.range.last + 1
        if (m.groupValues[2] != "m") continue
        val p = m.groupValues[1].split(';').map { it.toIntOrNull() ?: 0 }.ifEmpty { listOf(0) }
        var i = 0
        while (i < p.size) {
            val v = p[i]
            when {
                v == 0 -> { fg = null; bold = false }
                v == 1 -> bold = true
                v == 22 -> bold = false
                v in 30..37 -> fg = ANSI16[v - 30]
                v in 90..97 -> fg = ANSI16[v - 90 + 8]
                v == 39 -> fg = null
                v == 38 && p.getOrNull(i + 1) == 5 -> { fg = color256(p.getOrNull(i + 2) ?: 7); i += 2 }
                v == 38 && p.getOrNull(i + 1) == 2 -> { fg = Color(p.getOrNull(i + 2) ?: 0, p.getOrNull(i + 3) ?: 0, p.getOrNull(i + 4) ?: 0); i += 4 }
            }
            i++
        }
    }
    put(text.substring(last))
}


// ───────────────────────── Live commands ─────────────────────────

/** Types a line into a command that is still running on the PC (needs agent 1.9.24 or newer). */
suspend fun Api.liveInput(s: RoomSession, deviceId: String, callId: String, text: String) {
    exec(s, deviceId, "__FL_INPUT__$callId:${text.replace("\n", " ")}", 30_000L) { }
}

/** Stops the running command, like pressing Ctrl+C. */
suspend fun Api.liveStop(s: RoomSession, deviceId: String, callId: String) {
    exec(s, deviceId, "__FL_KILL__$callId", 30_000L) { }
}

/** Red bar shown while a command is still running: you can type to it, or stop it. */
@Composable
fun LiveBanner(onStop: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFFD93025)).padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("● LIVE", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text("Still running. Type to send input to it.", color = Color.White, fontSize = 11.sp, modifier = Modifier.weight(1f))
        Button(onClick = onStop, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFFD93025)), shape = RoundedCornerShape(10.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 0.dp), modifier = Modifier.padding(vertical = 2.dp)) { Text("Ctrl+C", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
    }
}

// ───────────────────────── CMD "color" ─────────────────────────

private val CMD_COLORS = listOf(0xFF000000, 0xFF3B78FF, 0xFF16C60C, 0xFF3A96DD, 0xFFE74856, 0xFF881798, 0xFFC19C00, 0xFFCCCCCC,
    0xFF767676, 0xFF6EA8FF, 0xFF4EE04E, 0xFF61D6D6, 0xFFFF6B6B, 0xFFB4009E, 0xFFF9F1A5, 0xFFFFFFFF).map { Color(it) }

/** The colors a CMD `color XY` command asks for (background X, text Y), or null when the line is not a color command. A bare `color` resets. */
fun cmdColor(line: String): Pair<Color?, Color?>? {
    val m = Regex("^color(?:\\s+([0-9a-fA-F]{1,2}))?$", RegexOption.IGNORE_CASE).find(line.trim()) ?: return null
    val code = m.groupValues[1]
    if (code.isEmpty()) return null to null
    val fg = CMD_COLORS[code.last().digitToInt(16)]
    val bg = if (code.length == 2) CMD_COLORS[code.first().digitToInt(16)] else null
    return bg to fg
}


// ───────────────────────── Agent repair ─────────────────────────

/**
 * Replaces the FileLink agent file on the PC with the newest checked build, for agents whose own updater cannot finish
 * (older agents tested the download under a name Node refuses to start). It downloads from the public mirror, checks the
 * SHA-256, starts the new file once to make sure it works, and only then swaps it in. The agent is restarted afterwards.
 */
fun repairAgentCommand(): String = psCommand(d("""§ErrorActionPreference='Stop'
try{
§base='https://raw.githubusercontent.com/hubeybzeynu/guardian-angel/main/cli/'
[Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12
§m=Invoke-RestMethod (§base+'manifest.json?t='+[guid]::NewGuid())
§id=§PID;§entry=§null;§node=§null
for(§i=0;§i -lt 10 -and -not §entry;§i++){
  §p=Get-CimInstance Win32_Process -Filter "ProcessId=§id"; if(-not §p){break}
  if(§p.Name -eq 'node.exe'){ §mm=[regex]::Match(§p.CommandLine,'([A-Za-z]:\\[^"]*?filelink[^"]*?\.mjs)'); if(§mm.Success){ §entry=§mm.Groups[1].Value; §node=§p.ExecutablePath; break } }
  §id=§p.ParentProcessId }
if(-not §entry){ throw 'Could not find the FileLink agent file on this PC' }
§next=§entry+'.next.mjs'
Invoke-WebRequest (§base+'filelink.mjs') -OutFile §next -UseBasicParsing
if((Get-FileHash §next -Algorithm SHA256).Hash.ToLower() -ne §m.bundle.sha256){ Remove-Item §next -Force; throw 'The download did not match its checksum' }
§v=& §node §next --version
if(("§v") -notmatch [regex]::Escape(§m.version)){ Remove-Item §next -Force; throw 'The new version did not start' }
Copy-Item §entry (§entry+'.bak') -Force
Move-Item §next §entry -Force
Write-Output ('__FLREPAIRED__'+§m.version)
}catch{ Write-Output ('ERR: '+§_.Exception.Message) }"""))
