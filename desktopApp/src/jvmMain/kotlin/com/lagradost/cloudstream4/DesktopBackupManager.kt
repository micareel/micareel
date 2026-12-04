package com.lagradost.cloudstream4

import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object DesktopBackupManager {
    private val backupFileNames = listOf(
        "settings.properties",
        "repositories.json",
        "desktop_library.json",
    )

    fun pickExportFile(): File? = runCatching {
        val dialog = FileDialog(null as Frame?, "Export MicaReel Backup", FileDialog.SAVE).apply {
            file = "micareel-backup.zip"
            isVisible = true
        }
        val dir = dialog.directory ?: return null
        val name = dialog.file ?: return null
        val finalName = if (name.endsWith(".zip", ignoreCase = true)) name else "$name.zip"
        File(dir, finalName)
    }.getOrNull()

    fun pickImportFile(): File? = runCatching {
        val dialog = FileDialog(null as Frame?, "Import MicaReel Backup", FileDialog.LOAD).apply {
            setFilenameFilter { _, name -> name.endsWith(".zip", ignoreCase = true) }
            isVisible = true
        }
        val dir = dialog.directory ?: return null
        val name = dialog.file ?: return null
        File(dir, name).takeIf { it.exists() && it.isFile }
    }.getOrNull()

    fun exportBackup(targetZip: File): Result<Int> = runCatching {
        val dataDir = DesktopRepositoryManager.defaultDataDir().apply { mkdirs() }
        var count = 0
        ZipOutputStream(targetZip.outputStream()).use { zos ->
            for (name in backupFileNames) {
                val src = File(dataDir, name)
                if (src.isFile) {
                    zos.putNextEntry(ZipEntry(name))
                    src.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                    count++
                }
            }
        }
        count
    }

    fun importBackup(sourceZip: File): Result<Int> = runCatching {
        val dataDir = DesktopRepositoryManager.defaultDataDir().apply { mkdirs() }
        var count = 0
        ZipInputStream(sourceZip.inputStream()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val cleanName = File(entry.name).name
                if (!entry.isDirectory && cleanName in backupFileNames) {
                    val dest = File(dataDir, cleanName)
                    dest.outputStream().use { out -> zis.copyTo(out) }
                    count++
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        count
    }
}
