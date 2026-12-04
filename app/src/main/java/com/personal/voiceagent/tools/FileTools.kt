package com.personal.voiceagent.tools

import android.os.Environment
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

object FileTools {

    private const val MAX_READ_BYTES = 32 * 1024

    private fun resolvePath(ruta: String): File {
        val cleaned = ruta.trim()
        val root = Environment.getExternalStorageDirectory()
        if (cleaned.isEmpty() || cleaned == "/" || cleaned == ".") {
            return root
        }
        val candidate = File(cleaned)
        return if (candidate.isAbsolute) candidate else File(root, cleaned)
    }

    fun listarArchivos(ruta: String): JsonObject {
        return try {
            val dir = resolvePath(ruta)
            if (!dir.exists()) {
                return buildJsonObject {
                    put("ok", false)
                    put("error", "La ruta no existe: ${dir.absolutePath}")
                }
            }
            if (!dir.isDirectory) {
                return buildJsonObject {
                    put("ok", false)
                    put("error", "La ruta no es una carpeta: ${dir.absolutePath}")
                }
            }
            val entries = dir.listFiles()?.sortedBy { it.name.lowercase() }.orEmpty()
            buildJsonObject {
                put("ok", true)
                put("ruta", dir.absolutePath)
                put("total", entries.size)
                put("elementos", buildJsonArray {
                    entries.take(100).forEach { file ->
                        add(buildJsonObject {
                            put("nombre", file.name)
                            put("tipo", if (file.isDirectory) "carpeta" else "archivo")
                            put("bytes", if (file.isFile) file.length() else 0L)
                        })
                    }
                })
            }
        } catch (e: Exception) {
            buildJsonObject {
                put("ok", false)
                put("error", e.message ?: "Error al listar archivos")
            }
        }
    }

    fun leerArchivo(ruta: String): JsonObject {
        return try {
            val file = resolvePath(ruta)
            if (!file.exists() || !file.isFile) {
                return buildJsonObject {
                    put("ok", false)
                    put("error", "Archivo no encontrado: ${file.absolutePath}")
                }
            }
            val bytes = file.inputStream().use { input ->
                val buffer = ByteArray(MAX_READ_BYTES)
                val read = input.read(buffer)
                if (read > 0) buffer.copyOf(read) else ByteArray(0)
            }
            val truncated = file.length() > MAX_READ_BYTES
            buildJsonObject {
                put("ok", true)
                put("ruta", file.absolutePath)
                put("truncado", truncated)
                put("contenido", String(bytes, Charsets.UTF_8))
            }
        } catch (e: Exception) {
            buildJsonObject {
                put("ok", false)
                put("error", e.message ?: "Error al leer archivo")
            }
        }
    }

    fun escribirArchivo(ruta: String, contenido: String): JsonObject {
        return try {
            val file = resolvePath(ruta)
            file.parentFile?.mkdirs()
            file.writeText(contenido, Charsets.UTF_8)
            buildJsonObject {
                put("ok", true)
                put("ruta", file.absolutePath)
                put("bytes_escritos", file.length())
            }
        } catch (e: Exception) {
            buildJsonObject {
                put("ok", false)
                put("error", e.message ?: "Error al escribir archivo")
            }
        }
    }

    fun borrarArchivo(ruta: String): JsonObject {
        return try {
            val file = resolvePath(ruta)
            if (!file.exists()) {
                return buildJsonObject {
                    put("ok", false)
                    put("error", "No existe el archivo o carpeta: ${file.absolutePath}")
                }
            }
            val deleted = if (file.isDirectory) file.deleteRecursively() else file.delete()
            buildJsonObject {
                put("ok", deleted)
                put("ruta", file.absolutePath)
                if (!deleted) put("error", "No se pudo borrar (verifica permisos MANAGE_EXTERNAL_STORAGE)")
            }
        } catch (e: Exception) {
            buildJsonObject {
                put("ok", false)
                put("error", e.message ?: "Error al borrar archivo")
            }
        }
    }
}
