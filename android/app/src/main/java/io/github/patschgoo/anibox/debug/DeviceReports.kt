package io.github.patschgoo.anibox.debug

import io.github.patschgoo.anibox.sync.SyncFolder
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * "Send debug info" also leaves the report in the sync folder, so the PC's Settings → Test report from all
 * devices can put every device's newest report into one .zip: `reports/<device>-<yyyymmdd-HHmmss>.txt`
 * (the device name is this phone's journal name without ".jsonl"). Only the newest [KEEP] of this device are
 * kept; files of other devices and anything else in the folder are never touched.
 */
object DeviceReports {
    const val DIR = "reports"
    const val KEEP = 5
    private val NAME = Regex("^(.+)-(\\d{8}-\\d{6})\\.txt$")

    /** "android-pixel-8-1a2b.jsonl" -> "android-pixel-8-1a2b". */
    fun deviceName(journal: String): String =
        journal.removeSuffix(".jsonl").replace(Regex("[^A-Za-z0-9_-]+"), "-").trim('-').ifEmpty { "android" }

    fun fileName(device: String, millis: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val f = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).apply { timeZone = zone }
        return "$device-${f.format(Date(millis))}.txt"
    }

    /** Is [name] a report of [device]? */
    fun isFrom(name: String, device: String): Boolean = NAME.matchEntire(name)?.groupValues?.get(1) == device

    /** This device's reports in [names] beyond the newest [keep] (oldest first), to be removed. */
    fun toRemove(names: List<String>, device: String, keep: Int = KEEP): List<String> {
        val mine = names.mapNotNull { n -> NAME.matchEntire(n)?.takeIf { it.groupValues[1] == device }?.let { it.groupValues[2] to n } }
            .sortedBy { it.first }
        return if (mine.size <= keep) emptyList() else mine.take(mine.size - keep).map { it.second }
    }

    /** Writes [data] as this device's newest report and removes its older ones; returns the file name. */
    @Throws(IOException::class)
    fun save(folder: SyncFolder, device: String, data: ByteArray, millis: Long = System.currentTimeMillis()): String {
        folder.ensureDir(DIR)
        val name = fileName(device, millis)
        folder.replace("$DIR/$name", "$DIR/.$name.part", data)
        for (old in toRemove(folder.listFiles(DIR), device)) {
            try {
                folder.delete("$DIR/$old")
            } catch (e: IOException) {
                DebugLog.w("debug", "An older debug report couldn't be removed from the sync folder", e)
            }
        }
        return name
    }
}
