// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.english

import helium314.keyboard.model.Tap
import helium314.keyboard.model.WordScore
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class EnglishModelLoaderTest {
    private val modelFiles = linkedMapOf(
        EnglishModelLoader.MODEL_FILE to "fake gguf bytes".toByteArray(),
        EnglishModelLoader.LETTERS_F32 to "fake letter rows".toByteArray(),
        EnglishModelLoader.LETTERS_JSON to """{"letters":"abc"}""".toByteArray(),
    )
    private lateinit var root: File
    private lateinit var target: File

    private class FakeEngine : EnglishModelEngine {
        override fun tokenize(text: String): IntArray = IntArray(0)
        override fun tap(x: Float, y: Float): Tap = Tap(intArrayOf(1), floatArrayOf(1f))
        override fun nextWords(contextIds: IntArray, taps: List<Tap>): List<WordScore> = emptyList()
        override fun close() {}
    }

    @BeforeTest fun setUp() {
        root = Files.createTempDirectory("english-model-loader-test").toFile()
        target = File(root, "no_backup/english_model")
    }

    @AfterTest fun tearDown() {
        deleteRecursively(root)
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun manifest(
        files: Map<String, ByteArray> = modelFiles,
        run: String = "test-run",
    ) = buildString {
        appendLine("# test manifest")
        appendLine("run=$run")
        files.forEach { (name, bytes) -> appendLine("$name=${sha256(bytes)}") }
    }.trimEnd()

    private fun assets(
        files: Map<String, ByteArray> = modelFiles,
        manifestText: String = manifest(files),
    ): MutableMap<String, ByteArray> = linkedMapOf(
        "${EnglishModelLoader.ASSET_DIR}/${EnglishModelLoader.MANIFEST_FILE}" to manifestText.toByteArray(),
    ).apply {
        files.forEach { (name, bytes) ->
            put("${EnglishModelLoader.ASSET_DIR}/$name", bytes)
        }
    }

    private fun loader(
        assets: Map<String, ByteArray>,
        opened: MutableList<Pair<File, File>> = mutableListOf(),
        onOpen: (File, File) -> Unit = { _, _ -> },
        writeAsset: ((InputStream, File) -> Unit)? = null,
        targetDirectory: File = target,
    ): EnglishModelLoader {
        val openAsset: (String) -> InputStream = { path ->
            assets[path]?.let { ByteArrayInputStream(it) } ?: throw FileNotFoundException(path)
        }
        val openEngine: (File, File) -> EnglishModelEngine = { gguf, letters ->
            opened += gguf to letters
            onOpen(gguf, letters)
            FakeEngine()
        }
        return if (writeAsset == null) {
            EnglishModelLoader(
                targetDirectory = targetDirectory,
                openAsset = openAsset,
                openEngine = openEngine,
            )
        } else {
            EnglishModelLoader(
                targetDirectory = targetDirectory,
                openAsset = openAsset,
                openEngine = openEngine,
                writeAsset = writeAsset,
            )
        }
    }

    @Test fun copiesFilesAndRecordsRunAndHashes() {
        val opened = mutableListOf<Pair<File, File>>()
        val engine = loader(assets(), opened).load()

        assertNotNull(engine)
        modelFiles.forEach { (name, bytes) ->
            assertContentEquals(bytes, File(target, name).readBytes(), name)
        }
        val info = File(target, EnglishModelLoader.MANIFEST_FILE).readText()
        assertTrue(info.contains("run=test-run"), info)
        modelFiles.forEach { (name, bytes) ->
            assertTrue(info.contains("$name=${sha256(bytes)}"), info)
        }
        assertEquals(File(target, EnglishModelLoader.MODEL_FILE), opened.single().first)
        assertEquals(target, opened.single().second)
    }

    @Test fun existingCorruptTargetFileIsReplaced() {
        target.mkdirs()
        File(target, EnglishModelLoader.MODEL_FILE).writeText("corrupt")

        loader(assets()).load()

        assertContentEquals(
            modelFiles.getValue(EnglishModelLoader.MODEL_FILE),
            File(target, EnglishModelLoader.MODEL_FILE).readBytes(),
        )
    }

    @Test fun checksumMismatchFailsWithoutOpeningModel() {
        val assets = assets()
        val corrupt = modelFiles.getValue(EnglishModelLoader.MODEL_FILE).copyOf()
        corrupt[0] = (corrupt[0].toInt() xor 1).toByte()
        assets["${EnglishModelLoader.ASSET_DIR}/${EnglishModelLoader.MODEL_FILE}"] = corrupt
        var opens = 0

        assertFailsWith<IOException> {
            loader(assets, onOpen = { _, _ -> opens++ }).load()
        }

        assertEquals(0, opens)
        assertFalse(File(target, EnglishModelLoader.MODEL_FILE).exists())
        assertFalse(File(target, "${EnglishModelLoader.MODEL_FILE}.tmp").exists())
    }

    @Test fun missingModelAssetFailsWithoutOpeningModel() {
        val assets = assets().apply {
            remove("${EnglishModelLoader.ASSET_DIR}/${EnglishModelLoader.MODEL_FILE}")
        }
        var opens = 0

        assertFailsWith<FileNotFoundException> {
            loader(assets, onOpen = { _, _ -> opens++ }).load()
        }

        assertEquals(0, opens)
    }

    @Test fun missingManifestFails() {
        val assets = assets().apply {
            remove("${EnglishModelLoader.ASSET_DIR}/${EnglishModelLoader.MANIFEST_FILE}")
        }

        assertFailsWith<FileNotFoundException> {
            loader(assets).load()
        }
    }

    @Test fun modelLoadFailureIsPropagated() {
        var opens = 0

        val error = assertFailsWith<IllegalStateException> {
            loader(assets(), onOpen = { _, _ ->
                opens++
                throw IllegalStateException("could not open model")
            }).load()
        }

        assertEquals("could not open model", error.message)
        assertEquals(1, opens)
    }

    @Test fun checksumChecksTheWrittenFile() {
        var opens = 0

        val error = assertFailsWith<IOException> {
            loader(
                assets(),
                onOpen = { _, _ -> opens++ },
                writeAsset = { input, destination ->
                    input.use { it.readBytes() }
                    destination.writeBytes("corrupt".toByteArray())
                },
            ).load()
        }

        assertTrue(error.message.orEmpty().contains("sha256 mismatch"), error.message)
        assertEquals(0, opens)
        assertFalse(File(target, EnglishModelLoader.MODEL_FILE).exists())
        assertTrue(target.listFiles().isNullOrEmpty(), target.listFiles()?.joinToString())
    }

    @Test fun concurrentFirstLoadsLeaveValidFiles() {
        val filesA = linkedMapOf(
            EnglishModelLoader.MODEL_FILE to "model A bytes".toByteArray(),
            EnglishModelLoader.LETTERS_F32 to "letters A".toByteArray(),
            EnglishModelLoader.LETTERS_JSON to """{"letters":"A"}""".toByteArray(),
        )
        val filesB = linkedMapOf(
            EnglishModelLoader.MODEL_FILE to "model B bytes".toByteArray(),
            EnglishModelLoader.LETTERS_F32 to "letters B".toByteArray(),
            EnglishModelLoader.LETTERS_JSON to """{"letters":"B"}""".toByteArray(),
        )
        val assetsA = assets(filesA, manifest(filesA, run = "run-a"))
        val assetsB = assets(filesB, manifest(filesB, run = "run-b"))
        val aAtGate = CountDownLatch(1)
        val bFinished = CountDownLatch(1)
        val slowLoaderA = EnglishModelLoader(
            targetDirectory = target,
            openAsset = { path ->
                if (path == "${EnglishModelLoader.ASSET_DIR}/${EnglishModelLoader.LETTERS_F32}") {
                    aAtGate.countDown()
                    bFinished.await(500, TimeUnit.MILLISECONDS)
                }
                assetsA[path]?.let { ByteArrayInputStream(it) } ?: throw FileNotFoundException(path)
            },
            openEngine = { _, _ -> FakeEngine() },
        )
        val loaderB = loader(assetsB)
        val failures = Collections.synchronizedList(mutableListOf<Throwable>())
        val threadA = Thread {
            try {
                slowLoaderA.load()
            } catch (error: Throwable) {
                failures += error
            }
        }
        val threadB = Thread {
            try {
                loaderB.load()
            } catch (error: Throwable) {
                failures += error
            } finally {
                bFinished.countDown()
            }
        }

        threadA.start()
        assertTrue(aAtGate.await(5, TimeUnit.SECONDS))
        threadB.start()
        threadA.join(5000)
        threadB.join(5000)
        assertFalse(threadA.isAlive)
        assertFalse(threadB.isAlive)
        assertTrue(failures.isEmpty(), failures.joinToString("\n") { it.toString() })

        val recorded = EnglishModelManifest.parse(
            File(target, EnglishModelLoader.MANIFEST_FILE).readText()
        )
        EnglishModelManifest.REQUIRED_FILES.forEach { name ->
            assertEquals(
                recorded.sha256[name],
                sha256(File(target, name).readBytes()),
                "$name does not match the recorded manifest",
            )
        }
    }

    private fun deleteRecursively(file: File) {
        if (file.isDirectory) file.listFiles()?.forEach(::deleteRecursively)
        file.delete()
    }
}
