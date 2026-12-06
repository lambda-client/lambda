/*
 * Copyright 2026 Lambda
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.lambda.command.commands

import com.lambda.Lambda.mc
import com.lambda.brigadier.argument.blockPredicate
import com.lambda.brigadier.argument.greedyString
import com.lambda.brigadier.argument.integer
import com.lambda.brigadier.argument.literal
import com.lambda.brigadier.argument.value
import com.lambda.brigadier.argument.word
import com.lambda.brigadier.execute
import com.lambda.brigadier.required
import com.lambda.command.LambdaCommand
import com.lambda.config.automation.AutomationConfig
import com.lambda.pathing.api.PathingService
import com.lambda.pathing.core.Stance
import com.lambda.pathing.goal.BlockGoal
import com.lambda.pathing.goal.ColumnGoal
import com.lambda.pathing.goal.DirectionGoal
import com.lambda.pathing.goal.Goal
import com.lambda.pathing.goal.NearGoal
import com.lambda.pathing.goal.YLevelGoal
import com.lambda.util.CommunicationUtils.info
import com.lambda.util.extension.CommandBuilder
import net.minecraft.command.CommandSource.suggestMatching
import net.minecraft.command.argument.BlockPredicateArgumentType
import net.minecraft.registry.Registries
import net.minecraft.util.Identifier
import net.minecraft.util.math.BlockPos
import java.util.UUID

/**
 * The one pathing command.
 *
 * - `path go <x> <y> <z> [<x> <y> <z> ...]` walks the waypoints in order. Intermediate waypoints are
 *   passed at speed as one continuous tape (Pathing setting "Waypoint Arrival"); the last rests. A bare
 *   `path go` walks the last waypoints again, or the plan `path plan` rehearsed for them.
 * - `path plan [<x> <y> <z> ...]` rehearses the waypoints (or the last ones) without moving: the search
 *   walks them in simulation and keeps refining the shortest tape; `path go` then walks it from the first frame.
 * - `path find <block>` walks next to the nearest block by path matching a block id, `#tag` or
 *   `[state]` filter: it collects the closest matches from loaded chunks, Lambda's terrain cache
 *   and Baritone's cache, compares them with one coarse search toward all of them, and walks to
 *   the one the cheapest route ends at; a remembered block is checked again once its chunk loads,
 *   and an unreachable one gives way to the next nearest. Bare `path find` shows the search.
 * - `path block <x> <y> <z>` walks to stand at or next to a block; `path near <x> <y> <z> <radius>` to any
 *   place within the radius; `path y <level>` to the nearest place at that height; `path xz <x> <z>` to the
 *   column at any height; `path direction [<yaw>] [<blocks>]` along a heading (default: the view), endlessly unless blocks are given.
 * - `path cancel` (or `path c`, `path stop`) stops the walk; `path clear` also wipes the published path and telemetry.
 *
 * Coordinates accept `~` and `~n` relative to the player's stance. The command
 * owns no planning or execution: it hands the route to [PathingService] and the
 * pathing session plans, certifies, and replays it. `PathingRenderer` draws the result.
 */
object PathCommand : LambdaCommand(
    name = "path",
    usage = "path <go|plan|find|follow|block|near|y|xz|direction|cancel|clear> -- go [<x> <y> <z> ...] | plan [<x> <y> <z> ...] | find <block> | follow <block|player|entity> <value> | block <x> <y> <z> | near <x> <y> <z> <radius> | y <level> | xz <x> <z> | direction [<yaw>] [<blocks>] | cancel | clear",
    description = "Walks to waypoints, or next to the nearest block of a type by path, along simulated, certified trajectories",
    examples = listOf("path go 10 100 20", "path go 10 64 20 40 70 -30", "path go ~ ~ ~20", "path plan 10 64 20", "path go", "path find chest", "path find #beds", "path follow block #pressure_plates", "path follow player Steve", "path follow entity cow", "path block 10 64 20", "path near ~ ~ ~30 4", "path y 11", "path xz 100 -200", "path direction", "path direction 90 200", "path cancel"),
) {
    override fun CommandBuilder.create() {
        required(literal("go")) {
            execute {
                val last = PathingWaypoints.last
                if (last.isEmpty()) {
                    info("Nothing to walk yet. `path go <x> <y> <z> [...]` walks waypoints; `path plan <x> <y> <z> [...]` rehearses them first.")
                    return@execute
                }
                walk(last)
            }
            required(greedyString("waypoints")) { waypoints ->
                execute {
                    val parsed = parse(waypoints().value()) ?: return@execute
                    walk(parsed)
                }
            }
        }

        required(literal("plan")) {
            execute {
                val last = PathingWaypoints.last
                if (last.isEmpty()) {
                    info("Nothing to plan yet. `path plan <x> <y> <z> [...]` rehearses waypoints without moving.")
                    return@execute
                }
                rehearse(last)
            }
            required(greedyString("waypoints")) { waypoints ->
                execute {
                    val parsed = parse(waypoints().value()) ?: return@execute
                    rehearse(parsed)
                }
            }
        }

        required(literal("find")) {
            execute {
                info(PathingService.findStatus)
            }
            required(blockPredicate("block", gameRegistry)) { block ->
                execute {
                    val predicate = block().value()
                    if ((predicate as? BlockPredicateArgumentType.BlockPredicate)?.hasNbt() == true) {
                        info("Block data filters ({...}) can't be checked against cached terrain; leave them out.")
                        return@execute
                    }
                    val context = block().context
                    val description = context.nodes.last().range.get(context.input)
                    PathingService.find(description, predicate)
                    info("Searching for $description...")
                }
            }
        }

        required(literal("follow")) {
            execute {
                info(PathingService.findStatus)
            }
            required(literal("player")) {
                required(word("name")) { name ->
                    suggests { _, builder ->
                        val self = mc.player
                        suggestMatching(mc.world?.players?.filter { it !== self }?.map { it.gameProfile.name }.orEmpty(), builder)
                    }
                    execute {
                        val wanted = name().value()
                        PathingService.follow(wanted) { world.players.firstOrNull { it !== player && it.gameProfile.name.equals(wanted, ignoreCase = true) } }
                        info("Following $wanted...")
                    }
                }
            }
            required(literal("entity")) {
                required(word("type or uuid")) { type ->
                    suggests { _, builder ->
                        val self = mc.player
                        val entities = mc.world?.entities?.filter { it !== self && it.isAlive }.orEmpty()
                        val types = entities.map { Registries.ENTITY_TYPE.getId(it.type).path }.distinct()
                        val nearest = self?.let { player -> entities.sortedBy { it.squaredDistanceTo(player) } }.orEmpty().take(MAX_UUID_SUGGESTIONS)
                        suggestMatching(types + nearest.map { it.uuidAsString }, builder)
                    }
                    execute {
                        val id = type().value()
                        val uuid = runCatching { UUID.fromString(id) }.getOrNull()
                        if (uuid != null) {
                            val named = mc.world?.entities?.firstOrNull { it.uuid == uuid }?.let { "${it.name.string} ($id)" } ?: id
                            PathingService.follow(named) { world.entities.firstOrNull { it.uuid == uuid && it.isAlive } }
                            info("Following $named...")
                            return@execute
                        }
                        val entityType = Identifier.tryParse(id)?.let { Registries.ENTITY_TYPE.getOptionalValue(it).orElse(null) }
                        if (entityType == null) {
                            info("Unknown entity type or uuid $id.")
                            return@execute
                        }
                        PathingService.follow("the nearest $id") {
                            world.entities.filter { it.type == entityType && it !== player && it.isAlive }.minByOrNull { it.squaredDistanceTo(player) }
                        }
                        info("Following the nearest $id...")
                    }
                }
            }
            required(literal("block")) {
                required(blockPredicate("block", gameRegistry)) { block ->
                    execute {
                        val predicate = block().value()
                        if ((predicate as? BlockPredicateArgumentType.BlockPredicate)?.hasNbt() == true) {
                            info("Block data filters ({...}) can't be checked against cached terrain; leave them out.")
                            return@execute
                        }
                        val context = block().context
                        val description = context.nodes.last().range.get(context.input)
                        PathingService.find(description, predicate, follow = true)
                        info("Following $description...")
                    }
                }
            }
        }

        required(literal("block")) {
            required(greedyString("position")) { position ->
                execute {
                    val tokens = tokens(position().value())
                    val stance = tokens.takeIf { it.size == 3 }?.let { triple(it) } ?: return@execute info("Expected `path block <x> <y> <z>`.")
                    walk(BlockGoal(BlockPos(stance.x, stance.y, stance.z)))
                }
            }
        }

        required(literal("near")) {
            required(greedyString("position and radius")) { arguments ->
                execute {
                    val tokens = tokens(arguments().value())
                    val stance = tokens.takeIf { it.size == 4 }?.let { triple(it.take(3)) }
                    val radius = tokens.getOrNull(3)?.toDoubleOrNull()?.takeIf { it > 0.0 && it <= MAX_NEAR_RADIUS }
                    if (stance == null || radius == null) return@execute info("Expected `path near <x> <y> <z> <radius>` with a radius up to $MAX_NEAR_RADIUS.")
                    walk(NearGoal(BlockPos(stance.x, stance.y, stance.z), radius))
                }
            }
        }

        required(literal("y")) {
            required(integer("level")) { level ->
                execute { walk(YLevelGoal(level().value())) }
            }
        }

        required(literal("xz")) {
            required(greedyString("column")) { column ->
                execute {
                    val player = mc.player ?: return@execute
                    val tokens = tokens(column().value())
                    val x = tokens.getOrNull(0)?.let { PathingWaypoints.coordinate(it, player.blockX) }
                    val z = tokens.getOrNull(1)?.let { PathingWaypoints.coordinate(it, player.blockZ) }
                    if (tokens.size != 2 || x == null || z == null) return@execute info("Expected `path xz <x> <z>`.")
                    walk(ColumnGoal(x, z))
                }
            }
        }

        required(literal("direction")) {
            execute { direction(null, null) }
            required(greedyString("yaw and blocks")) { arguments ->
                execute {
                    val tokens = tokens(arguments().value())
                    val yaw = tokens.getOrNull(0)?.let { if (it == "~") mc.player?.yaw else it.toFloatOrNull() }
                    val blocks = tokens.getOrNull(1)?.toIntOrNull()
                    if (tokens.isEmpty() || tokens.size > 2 || yaw == null || tokens.size == 2 && (blocks == null || blocks < MIN_DIRECTION_BLOCKS)) {
                        return@execute info("Expected `path direction [<yaw>|~] [<blocks>]`.")
                    }
                    direction(yaw, blocks)
                }
            }
        }

        for (word in listOf("cancel", "c", "stop")) {
            required(literal(word)) {
                execute {
                    PathingService.cancel()
                    info("Pathing cancelled.")
                }
            }
        }

        required(literal("clear")) {
            execute {
                PathingService.cancel()
                PathingService.clear()
                info("Cleared the published path.")
            }
        }
    }

    private const val MAX_UUID_SUGGESTIONS = 16
    private const val MAX_NEAR_RADIUS = 16.0
    private const val MIN_DIRECTION_BLOCKS = 4

    private fun walk(goal: Goal) {
        PathingService.walk(goal)
        info("Walking to ${goal.description}...")
    }

    private fun direction(yaw: Float?, blocks: Int?) {
        val player = mc.player ?: return
        val heading = yaw ?: player.yaw
        walk(DirectionGoal(player.pos, heading, blocks))
    }

    private fun tokens(raw: String): List<String> = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    private fun triple(tokens: List<String>): Stance? {
        val player = mc.player ?: return null
        val origin = Stance.of(player.pos, player.isOnGround)
        return PathingWaypoints.parse(tokens.joinToString(" "), origin)?.singleOrNull()
    }

    private fun walk(waypoints: List<Stance>) {
        PathingWaypoints.last = waypoints
        PathingService.route(AutomationConfig.DEFAULT, waypoints)
        info(PathingWaypoints.describe("Pathing", waypoints) + "...")
    }

    private fun rehearse(waypoints: List<Stance>) {
        PathingWaypoints.last = waypoints
        PathingService.rehearse(AutomationConfig.DEFAULT, waypoints)
        info(PathingWaypoints.describe("Rehearsing", waypoints) + " -- `path go` walks the best plan so far.")
    }

    /** Parses waypoint triples against the player's stance; reports on failure. */
    private fun parse(raw: String): List<Stance>? {
        val player = mc.player ?: return null
        val origin = Stance.of(player.pos, player.isOnGround)
        val parsed = PathingWaypoints.parse(raw, origin)
        if (parsed == null) {
            info("Expected coordinate triples (absolute, ~ or ~n): $usage")
        }
        return parsed
    }
}
