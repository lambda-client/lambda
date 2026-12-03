/*
 * Copyright 2026 Lambda
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package com.lambda.util

import com.lambda.Lambda.mc
import com.lambda.core.Loadable
import java.io.File
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.notExists

/**
 * Object responsible for managing the directory structure of the application.
 */
object FolderRegistry : Loadable {
    val minecraft: Path = mc.runDirectory.toPath()
    val lambda: Path = minecraft.resolve("lambda")
    val config: Path = lambda.resolve("config")
    val packetLogs: Path = lambda.resolve("packet-log")
    val replay: Path = lambda.resolve("replay")
    val cache: Path = lambda.resolve("cache")
    val capes: Path = cache.resolve("capes")
    val containers: Path = lambda.resolve("containers")
    val structure: Path = lambda.resolve("structure")
    val maps: Path = lambda.resolve("maps")
    val fonts: Path = lambda.resolve("fonts")
    val pathingDumps: Path = lambda.resolve("pathing-dumps")

    val File.relativeMCPath: Path get() = minecraft.relativize(toPath())

    override fun load(): String {
        val folders = listOf(lambda, config, packetLogs, replay, cache, capes, containers, structure, maps, fonts, pathingDumps)
        val createdFolders = folders.mapNotNull {
            if (it.notExists()) {
                it.createDirectories()
            } else null
        }
        return if (createdFolders.isNotEmpty()) {
            "Created directories: ${createdFolders.joinToString { minecraft.parent.relativize(it).toString() }}"
        } else "Loaded ${folders.size} directories"
    }
}
