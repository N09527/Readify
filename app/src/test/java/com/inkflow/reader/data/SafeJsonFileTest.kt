package com.inkflow.reader.data

import java.io.File
import java.io.IOException
import java.util.Collections
import kotlin.concurrent.thread
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A failed or interrupted write must leave the previous version of the file complete. */
class SafeJsonFileTest {

    @get:Rule
    val temp = TemporaryFolder()
    private val dir: File get() = temp.root

    private val oldText = document("舊", 200)
    private val newText = document("新", 300)

    private fun failingWrite(target: File, failAt: SafeJsonFile.Step) {
        val error = runCatching {
            SafeJsonFile.write(target, newText) { step -> if (step == failAt) throw IOException("test: $step") }
        }.exceptionOrNull()
        assertEquals("test: $failAt", error?.message)
    }

    @Test
    fun writesNewAndExistingFiles() {
        val target = File(dir, "state.json")
        SafeJsonFile.write(target, oldText)
        assertEquals(oldText, target.readText())
        SafeJsonFile.write(target, newText)
        assertEquals(newText, target.readText())
        assertEquals(listOf("state.json"), dir.list().orEmpty().toList())
    }

    @Test
    fun failureHalfwayKeepsTheOriginal() {
        val target = File(dir, "state.json").apply { writeText(oldText) }
        failingWrite(target, SafeJsonFile.Step.HALF_WRITTEN)
        assertArrayEquals(oldText.toByteArray(), target.readBytes())
    }

    @Test
    fun failureBeforeReplaceKeepsTheOriginal() {
        val target = File(dir, "state.json").apply { writeText(oldText) }
        failingWrite(target, SafeJsonFile.Step.BEFORE_REPLACE)
        assertArrayEquals(oldText.toByteArray(), target.readBytes())
    }

    @Test
    fun leftoverTempFileDoesNotBlockTheNextWrite() {
        val target = File(dir, "state.json").apply { writeText(oldText) }
        File(dir, "state.json.tmp").writeText("x".repeat(100_000))
        SafeJsonFile.write(target, newText)
        assertEquals(newText, target.readText())
        assertFalse(File(dir, "state.json.tmp").exists())
    }

    @Test
    fun neverOverwritesInPlaceWhenTheTempFileCannotBeCreated() {
        val target = File(dir, "state.json").apply { writeText(oldText) }
        File(dir, "state.json.tmp/occupied").mkdirs()
        assertTrue(runCatching { SafeJsonFile.write(target, newText) }.isFailure)
        assertArrayEquals(oldText.toByteArray(), target.readBytes())
    }

    @Test
    fun waitsForABriefReaderOfTheTarget() {
        // Only Windows refuses to replace a file that is open; elsewhere this passes without a retry.
        val target = File(dir, "state.json").apply { writeText(oldText) }
        val reader = target.inputStream()
        val closer = thread {
            Thread.sleep(50)
            reader.close()
        }
        SafeJsonFile.write(target, newText)
        closer.join()
        assertEquals(newText, target.readText())
    }

    @Test
    fun concurrentWritesLeaveOneCompleteVersion() {
        val target = File(dir, "state.json").apply { writeText(oldText) }
        val versions = (0 until 4).map { document("執行緒$it", 100 + it) }
        val errors = Collections.synchronizedList(mutableListOf<Throwable>())
        versions.map { text ->
            thread { repeat(25) { runCatching { SafeJsonFile.write(target, text) }.onFailure { errors.add(it) } } }
        }.forEach { it.join() }
        assertEquals(emptyList<Throwable>(), errors)
        assertTrue(target.readText() in versions)
    }

    @Test
    fun killedProcessLeavesACompleteVersion() {
        val target = File(dir, "state.json").apply { writeText(document("0", ENTRIES)) }
        val broken = (1..KILLS).mapNotNull { round ->
            killWhileWriting(SafeJsonFileKillTarget::class.java.name, target.path, delayMs = 5L * round)
            val text = target.readText()
            if (text.startsWith("[") && text.endsWith("]") && text.count { it == '{' } == ENTRIES) null
            else "round $round: ${text.length} chars"
        }
        assertEquals(emptyList<String>(), broken)
    }

    companion object {
        const val ENTRIES = 20_000
        const val KILLS = 12

        fun document(label: String, entries: Int): String =
            (0 until entries).joinToString(",\n", "[", "]") { """{"id":"$it","title":"$label"}""" }

        /** Starts [mainClass] in its own JVM, waits until it is writing, then kills it. */
        fun killWhileWriting(mainClass: String, argument: String, delayMs: Long) {
            val java = File(System.getProperty("java.home"), "bin/java").path
            val process = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), mainClass, argument)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            try {
                assertEquals("writing", process.inputStream.bufferedReader().readLine())
                Thread.sleep(delayMs)
            } finally {
                process.destroyForcibly().waitFor()
            }
        }
    }
}

/** Child process of [SafeJsonFileTest.killedProcessLeavesACompleteVersion]. */
object SafeJsonFileKillTarget {
    @JvmStatic
    fun main(args: Array<String>) {
        val target = File(args[0])
        val texts = listOf("甲", "乙").map { SafeJsonFileTest.document(it, SafeJsonFileTest.ENTRIES) }
        SafeJsonFile.write(target, texts[0])
        println("writing")
        while (true) texts.forEach { SafeJsonFile.write(target, it) }
    }
}
