package com.personal.voiceagent.tools

import android.content.Context
import android.content.Intent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class AppLauncherTool(private val context: Context) {

    fun abrirApp(nombrePaquete: String): JsonObject {
        val query = nombrePaquete.trim()
        if (query.isEmpty()) {
            return buildJsonObject {
                put("ok", false)
                put("error", "El nombre de paquete está vacío.")
            }
        }

        val pm = context.packageManager

        // 1. Intento directo por nombre de paquete exacto
        val directIntent = pm.getLaunchIntentForPackage(query)
        if (directIntent != null) {
            directIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(directIntent)
            return buildJsonObject {
                put("ok", true)
                put("paquete", query)
            }
        }

        // 2. Búsqueda flexible por nombre visible o coincidencia parcial de paquete
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val apps = pm.queryIntentActivities(mainIntent, 0)
        val match = apps.firstOrNull { resolveInfo ->
            val pkg = resolveInfo.activityInfo.packageName
            val label = resolveInfo.loadLabel(pm).toString()
            pkg.equals(query, ignoreCase = true) ||
                label.equals(query, ignoreCase = true) ||
                label.contains(query, ignoreCase = true) ||
                pkg.contains(query, ignoreCase = true)
        }

        if (match != null) {
            val matchedPkg = match.activityInfo.packageName
            val launchIntent = pm.getLaunchIntentForPackage(matchedPkg)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
                return buildJsonObject {
                    put("ok", true)
                    put("paquete", matchedPkg)
                    put("app", match.loadLabel(pm).toString())
                }
            }
        }

        return buildJsonObject {
            put("ok", false)
            put("error", "No se encontró ninguna aplicación instalada que coincida con '$query'.")
        }
    }
}
