package com.filelink.app

/** One PC with several signed-in Windows users shows as one entry with its users under it. The server ends os_info with " · user: X · pc: ID". */
sealed class PcEntry {
    data class Single(val device: DeviceRow) : PcEntry()
    data class Group(val pc: String, val title: String, val members: List<Pair<DeviceRow, String>>) : PcEntry()
}

private val PC_RE = Regex("· pc: ([a-f0-9]{16})\\s*$")
private val USER_RE = Regex("· user: (.+?)(?= · pc: |$)")

fun pcIdOf(d: DeviceRow): String? = PC_RE.find(d.osInfo)?.groupValues?.get(1)
fun userOf(d: DeviceRow): String? = USER_RE.find(d.osInfo)?.groupValues?.get(1)?.trim()
fun pcTitleOf(d: DeviceRow): String { val u = userOf(d); return if (u != null && d.name.endsWith(" · $u")) d.name.dropLast(u.length + 3) else d.name }

fun groupPcs(list: List<DeviceRow>): List<PcEntry> {
    val byPc = list.mapNotNull { d -> pcIdOf(d)?.let { it to d } }.groupBy({ it.first }, { it.second })
    val done = HashSet<String>()
    val out = ArrayList<PcEntry>()
    for (d in list) {
        val pc = pcIdOf(d)
        val members = if (pc == null) null else byPc[pc]
        if (pc == null || members == null || members.size < 2) { out.add(PcEntry.Single(d)); continue }
        if (!done.add(pc)) continue
        out.add(PcEntry.Group(pc, pcTitleOf(members.first()), members.map { it to (userOf(it) ?: it.name) }))
    }
    return out
}
