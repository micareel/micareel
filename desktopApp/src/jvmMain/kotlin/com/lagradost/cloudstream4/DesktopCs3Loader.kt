package com.lagradost.cloudstream4

import android.content.Context
import com.googlecode.d2j.dex.Dex2jar
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.Plugin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import java.io.File
import java.net.URLClassLoader
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Experimental Windows JVM loader for CloudStream `.cs3` (Android DEX) extensions.
 * Translates `classes.dex` to a cached JVM `.jar` via dex2jar, repairs D8 `_impl`
 * method-name sanitization on Kotlin stdlib value classes, and invokes the plugin
 * with lightweight Android stub shims.
 */
object DesktopCs3Loader {
    private val mutex = Mutex()
    private val desktopContext = Context()
    private val loadedProvidersByFile = mutableMapOf<String, List<MainAPI>>()
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val dexCacheDir: File
        get() = File(DesktopRepositoryManager.defaultDataDir(), "DexCache").apply { mkdirs() }

    suspend fun loadProviders(cs3Path: String): Result<List<MainAPI>> = withContext(Dispatchers.IO) {
        mutex.withLock {
            loadedProvidersByFile[cs3Path]?.let { cached ->
                return@withContext Result.success(cached)
            }

            runCatching {
                val cs3File = File(cs3Path)
                require(cs3File.exists()) { "Extension file not found: $cs3Path" }

                val manifest = readManifest(cs3File)
                val className = manifest.pluginClassName
                    ?.takeIf { it.isNotBlank() }
                    ?: error("Missing pluginClassName in manifest.json")

                val cachedJar = File(dexCacheDir, "${cs3File.nameWithoutExtension}_${cs3File.lastModified()}_v2.jar")
                if (!cachedJar.exists() || cachedJar.length() == 0L) {
                    val rawJar = File(dexCacheDir, "${cachedJar.name}.raw.jar")
                    val fixedJar = File(dexCacheDir, "${cachedJar.name}.tmp")
                    rawJar.delete()
                    fixedJar.delete()

                    Dex2jar.from(cs3File)
                        .skipDebug(true)
                        .to(rawJar.toPath())

                    patchKotlinStdlibCalls(rawJar, fixedJar)
                    rawJar.delete()

                    if (!fixedJar.renameTo(cachedJar)) {
                        fixedJar.copyTo(cachedJar, overwrite = true)
                        fixedJar.delete()
                    }
                }

                val loader = URLClassLoader(arrayOf(cachedJar.toURI().toURL()), DesktopCs3Loader::class.java.classLoader)
                val pluginClass = loader.loadClass(className)
                val instance = pluginClass.getDeclaredConstructor().newInstance() as? BasePlugin
                    ?: error("$className does not extend BasePlugin")

                instance.filename = cs3File.absolutePath

                if (instance is Plugin) {
                    instance.load(desktopContext)
                } else {
                    instance.load()
                }

                val registered = APIHolder.allProviders.filter { it.sourcePlugin == cs3File.absolutePath }
                loadedProvidersByFile[cs3Path] = registered
                registered
            }
        }
    }

    suspend fun evictPlugin(cs3Path: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            loadedProvidersByFile.remove(cs3Path)
            APIHolder.allProviders.removeAll { it.sourcePlugin == cs3Path }
            val baseName = File(cs3Path).nameWithoutExtension
            dexCacheDir.listFiles { file ->
                file.isFile && file.name.startsWith("${baseName}_") && file.extension.equals("jar", ignoreCase = true)
            }?.forEach { jar ->
                runCatching { jar.delete() }
            }
        }
    }

    /**
     * Android's D8 compiler replaces `-` with `_` in Kotlin value-class synthetic methods
     * (e.g. `kotlin.Result.constructor-impl` -> `constructor_impl`). Restore `-` when targeting
     * `kotlin/` stdlib classes so calls resolve against standard JVM `kotlin-stdlib`.
     */
    private fun patchKotlinStdlibCalls(inputJar: File, outputJar: File) {
        ZipFile(inputJar).use { zipIn ->
            ZipOutputStream(outputJar.outputStream().buffered()).use { zipOut ->
                val entries = zipIn.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val bytes = zipIn.getInputStream(entry).use { it.readBytes() }
                    val outBytes = if (entry.name.endsWith(".class")) {
                        patchClassBytes(bytes)
                    } else {
                        bytes
                    }
                    zipOut.putNextEntry(ZipEntry(entry.name))
                    zipOut.write(outBytes)
                    zipOut.closeEntry()
                }
            }
        }
    }

    private fun patchClassBytes(classBytes: ByteArray): ByteArray {
        val reader = ClassReader(classBytes)
        val writer = ClassWriter(reader, 0)
        val visitor = object : ClassVisitor(Opcodes.ASM9, writer) {
            override fun visitMethod(
                access: Int,
                name: String?,
                descriptor: String?,
                signature: String?,
                exceptions: Array<out String>?,
            ): MethodVisitor {
                val mv = super.visitMethod(access, name, descriptor, signature, exceptions)
                return object : MethodVisitor(Opcodes.ASM9, mv) {
                    override fun visitMethodInsn(
                        opcode: Int,
                        owner: String?,
                        methodName: String?,
                        methodDescriptor: String?,
                        isInterface: Boolean,
                    ) {
                        val fixedName = if (
                            owner != null &&
                            owner.startsWith("kotlin/") &&
                            methodName != null &&
                            methodName.contains("_impl")
                        ) {
                            methodName.replace("_impl", "-impl")
                        } else {
                            methodName
                        }
                        super.visitMethodInsn(opcode, owner, fixedName, methodDescriptor, isInterface)
                    }
                }
            }
        }
        reader.accept(visitor, 0)
        return writer.toByteArray()
    }

    private fun readManifest(cs3File: File): BasePlugin.Manifest {
        ZipFile(cs3File).use { zip ->
            val entry = zip.getEntry("manifest.json")
                ?: error("manifest.json not found in ${cs3File.name}")
            val text = zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).readText()
            return json.decodeFromString<BasePlugin.Manifest>(text)
        }
    }
}
