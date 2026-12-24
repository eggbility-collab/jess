package com.eggbility.jess

import android.content.Context
import android.content.Intent

object AppLauncher {

    /** Returns (label, packageName) for every app that has a launcher icon. */
    fun launchableApps(ctx: Context): List<Pair<String, String>> {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = try {
            pm.queryIntentActivities(intent, 0)
        } catch (e: Exception) {
            emptyList()
        }
        return list.mapNotNull { ri ->
            val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
            val label = try {
                ri.loadLabel(pm).toString()
            } catch (e: Exception) {
                pkg
            }
            label to pkg
        }.distinctBy { it.second }
    }

    fun findPackage(ctx: Context, query: String): String? {
        val q = query.lowercase().trim()
        if (q.isEmpty()) return null
        val apps = launchableApps(ctx)
        apps.firstOrNull { it.first.equals(q, ignoreCase = true) }?.let { return it.second }
        apps.firstOrNull { it.first.lowercase().startsWith(q) }?.let { return it.second }
        apps.firstOrNull { it.first.lowercase().contains(q) }?.let { return it.second }
        val compact = q.replace(" ", "")
        apps.firstOrNull {
            val p = it.second.lowercase()
            p.endsWith(".$compact") || p.contains(".$compact") || p.contains(compact)
        }?.let { return it.second }
        return null
    }

    fun open(ctx: Context, query: String): Boolean {
        val pkg = findPackage(ctx, query) ?: return false
        val i = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return try {
            ctx.startActivity(i)
            true
        } catch (e: Exception) {
            false
        }
    }
}
