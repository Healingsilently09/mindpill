package com.mindpill.app.domain.sync

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

/**
 * A [SyncSnapshot] as compact bytes (binary, then Deflate-compressed) for the end-to-end
 * encrypted backup. Compression happens before encryption (ciphertext doesn't compress).
 */
object SnapshotCodec {
    private const val FORMAT = 1
    private const val MAX_ITEMS = 5_000_000

    fun encode(s: SyncSnapshot): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(DeflaterOutputStream(bytes, Deflater(Deflater.BEST_COMPRESSION))).use { out ->
            out.writeInt(FORMAT)
            // Sorted, so the same data always encodes to the same bytes (and compresses better).
            out.writeInt(s.reels.size)
            s.reels.sortedWith(compareBy({ it.timestamp }, { it.platform })).forEach {
                out.writeLong(it.timestamp)
                out.text(it.platform)
            }
            out.writeInt(s.watch.size)
            s.watch.sortedWith(compareBy({ it.start }, { it.platform }, { it.kind }, { it.durationMs })).forEach {
                out.writeLong(it.start)
                out.writeLong(it.durationMs)
                out.text(it.platform)
                out.text(it.kind)
            }
            out.writeInt(s.schedules.size)
            s.schedules.sortedBy { it.identity }.forEach {
                out.text(it.name)
                out.writeInt(it.startMinute)
                out.writeInt(it.endMinute)
                out.writeInt(it.daysMask)
                out.writeBoolean(it.enabled)
            }
            out.writeInt(s.challenges.size)
            s.challenges.sortedBy { it.identity }.forEach {
                out.text(it.challengeId)
                out.writeLong(it.startEpochDay)
                out.text(it.status)
                out.writeBoolean(it.endedEpochDay != null)
                out.writeLong(it.endedEpochDay ?: 0L)
            }
            out.writeInt(s.study.size)
            s.study.toSortedMap().forEach { (day, minutes) ->
                out.writeLong(day)
                out.writeInt(minutes.size)
                minutes.forEach(out::writeInt)
            }
            out.writeInt(s.settings.size)
            s.settings.toSortedMap().forEach { (k, v) ->
                out.text(k)
                out.text(v)
            }
            out.writeLong(s.settingsUpdatedAt)
        }
        return bytes.toByteArray()
    }

    fun decode(data: ByteArray): SyncSnapshot = DataInputStream(InflaterInputStream(ByteArrayInputStream(data))).use { inp ->
        val format = inp.readInt()
        require(format == FORMAT) { "Backup format $format needs a newer MindPill" }
        val reels = HashSet<ReelRecord>()
        repeat(inp.count()) { reels += ReelRecord(inp.readLong(), inp.text()) }
        val watch = HashSet<WatchRecord>()
        repeat(inp.count()) { watch += WatchRecord(inp.readLong(), inp.readLong(), inp.text(), inp.text()) }
        val schedules = HashSet<ScheduleRecord>()
        repeat(inp.count()) { schedules += ScheduleRecord(inp.text(), inp.readInt(), inp.readInt(), inp.readInt(), inp.readBoolean()) }
        val challenges = HashSet<ChallengeRecord>()
        repeat(inp.count()) {
            val id = inp.text()
            val start = inp.readLong()
            val status = inp.text()
            val hasEnd = inp.readBoolean()
            val end = inp.readLong()
            challenges += ChallengeRecord(id, start, status, end.takeIf { hasEnd })
        }
        val study = LinkedHashMap<Long, List<Int>>()
        repeat(inp.count()) {
            val day = inp.readLong()
            study[day] = List(inp.count()) { inp.readInt() }
        }
        val settings = LinkedHashMap<String, String>()
        repeat(inp.count()) { settings[inp.text()] = inp.text() }
        SyncSnapshot(reels, watch, schedules, challenges, study, settings, inp.readLong())
    }

    private fun DataOutputStream.text(s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        writeInt(b.size)
        write(b)
    }

    private fun DataInputStream.text(): String {
        val n = count()
        return ByteArray(n).also(::readFully).toString(Charsets.UTF_8)
    }

    private fun DataInputStream.count(): Int = readInt().also { require(it in 0..MAX_ITEMS) { "Corrupt backup" } }
}
