package com.lambda.module.modules.render.ruler

import com.google.gson.GsonBuilder
import com.lambda.Lambda
import net.fabricmc.loader.api.FabricLoader
import java.nio.file.Files
import java.nio.file.Path

object LockedStore {
    data class Locked(
        val world: String,
        val dimension: String,
        val kind: String,
        val ax: Int, val ay: Int, val az: Int,
        val bx: Int, val by: Int, val bz: Int,
        val raise: Int,
        val size: Int,
        val height: Int,
        val cuts: List<Long>? = null,
        val orient: Int = 0,
    )

    private val gson = GsonBuilder().setPrettyPrinting().create()
    private val file: Path = FabricLoader.getInstance().configDir.resolve("measuringtape-locked.json")
    private val all = ArrayList<Locked>()

    var version = 0; private set

    init {
        load()
    }

    fun entries(world: String, dimension: String) = all.filter { it.world == world && it.dimension == dimension }

    fun add(entry: Locked) {
        all.add(entry)
        changed()
    }

    fun replace(old: Locked, new: Locked) {
        val index = all.indexOfFirst { it === old }
        if (index < 0) return
        all[index] = new
        changed()
    }

    fun removeLast(world: String, dimension: String): Boolean {
        val index = all.indexOfLast { it.world == world && it.dimension == dimension }
        if (index < 0) return false
        all.removeAt(index)
        changed()
        return true
    }

    fun removeAll(world: String, dimension: String): Int {
        val before = all.size
        all.removeAll { it.world == world && it.dimension == dimension }
        if (all.size != before) changed()
        return before - all.size
    }

    fun clear() {
        if (all.isEmpty()) return
        all.clear()
        changed()
    }

    private fun changed() {
        version++
        try {
            Files.createDirectories(file.parent)
            Files.writeString(file, gson.toJson(all))
        } catch (e: Exception) {
            Lambda.LOG.error("Could not save the locked shapes to $file", e)
        }
    }

    private fun load() {
        if (!Files.exists(file)) return
        try {
            val saved = gson.fromJson(Files.readString(file), Array<Locked>::class.java) ?: return
            // Gson leaves out what a damaged file does not have, those entries are skipped
            @Suppress("SENSELESS_COMPARISON")
            all.addAll(saved.filter { it != null && it.world != null && it.dimension != null && it.kind != null })
        } catch (e: Exception) {
            Lambda.LOG.error("Could not read the locked shapes from $file", e)
        }
    }
}
