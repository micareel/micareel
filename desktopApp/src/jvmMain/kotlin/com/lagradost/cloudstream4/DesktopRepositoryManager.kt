package com.lagradost.cloudstream4

import com.lagradost.cloudstream3.InternalAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream4.viewmodels.DigestPair
import com.lagradost.cloudstream4.viewmodels.Plugin
import com.lagradost.cloudstream4.viewmodels.PluginDownloadSource
import com.lagradost.cloudstream4.viewmodels.PluginInfo
import com.lagradost.cloudstream4.viewmodels.PluginStatus
import com.lagradost.cloudstream4.viewmodels.RepositoryInfo
import com.lagradost.cloudstream4.viewmodels.RepositoryManager
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.uuid.Uuid

@Serializable
private data class StoredRepository(
    val iconUrl: String? = null,
    val name: String,
    val url: String,
    val description: String? = null,
)

@Serializable
private data class RepoManifest(
    val iconUrl: String? = null,
    val name: String = "Repository",
    val description: String? = null,
    val manifestVersion: Int = 1,
    val pluginLists: List<String> = emptyList(),
)

@Serializable
private data class SitePluginJson(
    val url: String,
    val status: Int = 1,
    val version: Int = 1,
    val apiVersion: Int = 1,
    val name: String,
    val internalName: String,
    val authors: List<String> = emptyList(),
    val description: String? = null,
    val repositoryUrl: String? = null,
    val tvTypes: List<String>? = null,
    val language: String? = null,
    val iconUrl: String? = null,
    val fileSize: Long? = null,
    val fileHash: String? = null,
)

/**
 * Windows/JVM [RepositoryManager] implementation for [com.lagradost.cloudstream4.viewmodels.ExtensionsViewModel2].
 * Persists repository metadata in `%APPDATA%\CloudStream\repositories.json` and stores
 * downloaded `.cs3` extension packages in `%APPDATA%\CloudStream\Extensions`.
 */
@OptIn(InternalAPI::class)
class DesktopRepositoryManager(
    private val baseDir: File = defaultDataDir(),
) : RepositoryManager {

    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val reposFile = File(baseDir, "repositories.json")
    private val extensionsDir = File(baseDir, "Extensions")

    override fun getRepositories(): List<RepositoryInfo> = synchronized(lock) {
        if (!reposFile.exists()) return emptyList()
        return runCatching {
            val stored = json.decodeFromString<List<StoredRepository>>(reposFile.readText(Charsets.UTF_8))
            stored.map { RepositoryInfo(it.iconUrl, it.name, it.url, it.description) }
        }.getOrElse { emptyList() }
    }

    private fun saveRepositories(list: List<RepositoryInfo>) {
        synchronized(lock) {
            baseDir.mkdirs()
            val stored = list.map { StoredRepository(it.iconUrl, it.name, it.url, it.description) }
            reposFile.writeText(json.encodeToString(stored), Charsets.UTF_8)
        }
    }

    override suspend fun getPlugins(
        repository: RepositoryInfo,
        repositoryUuid: Uuid,
    ): Pair<RepositoryInfo, List<Plugin>> = withContext(Dispatchers.IO) {
        val resolvedUrl = resolveRepoInputUrl(repository.url)
            ?: throw IllegalArgumentException("Invalid repository URL or shortcode: ${repository.url}")

        val manifestText = app.get(resolvedUrl, cacheTime = 15, cacheUnit = TimeUnit.MINUTES).text
        val manifest = json.decodeFromString<RepoManifest>(manifestText)

        val updatedRepo = repository.copy(
            iconUrl = manifest.iconUrl ?: repository.iconUrl,
            name = manifest.name.ifBlank { repository.name },
            url = resolvedUrl,
            description = manifest.description ?: repository.description,
        )

        val plugins = mutableListOf<Plugin>()
        for (listUrl in manifest.pluginLists) {
            val listText = runCatching {
                app.get(listUrl, cacheTime = 15, cacheUnit = TimeUnit.MINUTES).text
            }.getOrNull() ?: continue

            val sitePlugins = runCatching {
                json.decodeFromString<List<SitePluginJson>>(listText)
            }.getOrElse { emptyList() }

            for (item in sitePlugins) {
                val targetFile = pluginFileFor(item.internalName)
                val downloadLocation = if (targetFile.exists()) targetFile.absolutePath else null
                val mappedTypes = item.tvTypes
                    ?.mapNotNull { raw -> TvType.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } }
                    .orEmpty()
                    .toPersistentList()

                plugins.add(
                    Plugin(
                        info = PluginInfo(
                            name = item.name,
                            internalName = item.internalName,
                            version = item.version,
                            tvTypes = mappedTypes,
                            authors = item.authors.toPersistentList(),
                            status = item.status,
                            iconUrl = item.iconUrl,
                            language = item.language,
                            description = item.description,
                            repositoryUrl = item.repositoryUrl,
                        ),
                        source = PluginDownloadSource(
                            size = item.fileSize,
                            internalName = item.internalName,
                            pluginUrl = item.url,
                            repositoryUrl = resolvedUrl,
                            digest = DigestPair.parse(item.fileHash),
                        ),
                        status = PluginStatus.Idle,
                        downloadLocation = downloadLocation,
                        repository = repositoryUuid,
                    )
                )
            }
        }

        updatedRepo to plugins
    }

    override fun getLocalPlugins(localUuid: Uuid): List<Plugin> {
        extensionsDir.mkdirs()
        val files = extensionsDir.listFiles { file -> file.isFile && file.extension.equals("cs3", ignoreCase = true) }
            ?: return emptyList()

        return files.map { file ->
            val baseName = file.nameWithoutExtension
            Plugin(
                info = PluginInfo(
                    name = baseName,
                    internalName = baseName,
                    version = 1,
                    tvTypes = emptyList<TvType>().toPersistentList(),
                    authors = emptyList<String>().toPersistentList(),
                    status = 1,
                    iconUrl = null,
                    language = null,
                    description = "Downloaded extension (${file.length() / 1024} KB)",
                    repositoryUrl = null,
                ),
                source = null,
                status = PluginStatus.Idle,
                downloadLocation = file.absolutePath,
                repository = localUuid,
            )
        }
    }

    override suspend fun deletePlugin(location: String) = withContext(Dispatchers.IO) {
        DesktopCs3Loader.evictPlugin(location)
        val file = File(location)
        if (file.exists() && !file.delete()) {
            throw IllegalStateException("Could not delete plugin file: $location")
        }
    }

    override suspend fun deleteRepository(repository: RepositoryInfo) {
        val current = getRepositories().filterNot { it.url == repository.url }
        saveRepositories(current)
    }

    override suspend fun downloadPlugin(
        source: PluginDownloadSource,
        downloadProgress: (Long, Long?) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        extensionsDir.mkdirs()
        val targetFile = pluginFileFor(source.internalName)
        val tempFile = File(extensionsDir, "${targetFile.name}.tmp")

        val response = app.get(source.pluginUrl).okhttpResponse
        val body = response.body
        val totalBytes = body.contentLength().takeIf { it > 0 } ?: source.size

        var downloaded = 0L
        body.byteStream().use { input ->
            tempFile.outputStream().use { output ->
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    output.write(buffer, 0, read)
                    downloaded += read
                    downloadProgress(downloaded, totalBytes)
                }
            }
        }

        source.digest?.let { expected ->
            if (expected.algorithm.equals("sha256", ignoreCase = true)) {
                val actual = sha256Bytes(tempFile)
                if (!actual.contentEquals(expected.digest)) {
                    tempFile.delete()
                    throw SecurityException("SHA-256 verification failed for ${source.internalName}")
                }
            }
        }

        DesktopCs3Loader.evictPlugin(targetFile.absolutePath)
        Files.move(
            tempFile.toPath(),
            targetFile.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
        targetFile.absolutePath
    }

    override suspend fun updateRepositoryInfo(repository: RepositoryInfo) {
        val current = getRepositories().toMutableList()
        val index = current.indexOfFirst { it.url == repository.url }
        if (index >= 0) {
            current[index] = repository
        } else {
            current.add(repository)
        }
        saveRepositories(current)
    }

    private fun pluginFileFor(internalName: String): File {
        val sanitized = internalName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(extensionsDir, "$sanitized.cs3")
    }

    private fun sha256Bytes(file: File): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest()
    }

    private suspend fun resolveRepoInputUrl(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.matches(Regex("^https?://.*"))) {
            return trimmed
        }
        val repoSchemeRegex = Regex("^(cloudstreamrepo://)|(https://cs\\.repo/\\??)")
        if (repoSchemeRegex.containsMatchIn(trimmed)) {
            val stripped = trimmed.replace(repoSchemeRegex, "")
            return if (stripped.matches(Regex("^https?://.*"))) stripped else "https://$stripped"
        }
        if (trimmed.matches(Regex("^[a-zA-Z0-9!_-]+$"))) {
            val redirectUrl = if (trimmed.startsWith("!")) {
                "https://py.md/${trimmed.removePrefix("!")}"
            } else {
                "https://cutt.ly/$trimmed"
            }
            val location = runCatching {
                app.get(redirectUrl, allowRedirects = false).headers["Location"]
            }.getOrNull() ?: return null

            if (location.endsWith("/404") || location.removeSuffix("/") == "https://py.md" || location.removeSuffix("/") == "https://cutt.ly") {
                return null
            }
            return location
        }
        return null
    }

    companion object {
        fun defaultDataDir(): File {
            val appData = System.getenv("APPDATA")
            return if (!appData.isNullOrBlank()) {
                File(appData, "CloudStream")
            } else {
                File(System.getProperty("user.home"), ".config/CloudStream")
            }
        }
    }
}
