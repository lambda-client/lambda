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

package com.lambda.command.commands

import com.google.gson.JsonObject
import com.lambda.Lambda.mc
import com.lambda.brigadier.argument.string
import com.lambda.brigadier.argument.value
import com.lambda.brigadier.execute
import com.lambda.brigadier.required
import com.lambda.command.LambdaCommand
import com.lambda.module.modules.client.TwoB2tApi
import com.lambda.module.modules.client.TwoB2tApi.ApiResult
import com.lambda.threading.runIO
import com.lambda.util.CommunicationUtils.info
import com.lambda.util.CommunicationUtils.warn
import com.lambda.util.extension.CommandBuilder
import com.lambda.util.text.buildText
import com.lambda.util.text.highlighted
import com.lambda.util.text.literal
import net.minecraft.command.CommandSource.suggestMatching

private fun onlinePlayerNames(): List<String> =
	mc.networkHandler?.playerList?.map { it.profile.name } ?: emptyList()

private fun LambdaCommand.requireEnabled(): Boolean {
	if (TwoB2tApi.isDisabled) {
		warn("2b2tAPI module is disabled. Enable it to use this command.")
		return false
	}
	return true
}

private fun JsonObject.strOrNull(key: String): String? =
	get(key)?.takeIf { !it.isJsonNull }?.asString

private fun JsonObject.longOrZero(key: String): Long =
	get(key)?.takeIf { !it.isJsonNull }?.asLong ?: 0L

private fun JsonObject.boolOrFalse(key: String): Boolean =
	get(key)?.takeIf { !it.isJsonNull }?.asBoolean ?: false

@Suppress("unused")
object StatsCommand : LambdaCommand(
	name = "stats",
	aliases = setOf("2bstats"),
	usage = "stats [player]",
	description = "Shows 2b2t player statistics from api.2b2t.vc",
	examples = listOf("stats", "stats hausemaster")
) {
	override fun CommandBuilder.create() {
		execute { runStats(mc.session?.username) }
		required(string("player")) { playerArg ->
			suggests { _, builder -> suggestMatching(onlinePlayerNames(), builder) }
			execute { runStats(playerArg().value()) }
		}
	}

	private fun runStats(target: String?) {
		if (!requireEnabled() || target.isNullOrBlank()) return
		runIO {
			when (val result = TwoB2tApi.fetchJson("/stats/player?playerName=${TwoB2tApi.encodeParam(target)}")) {
				is ApiResult.Success -> {
					val j = result.json
					val joins = j.longOrZero("joinCount")
					val kills = j.longOrZero("killCount")
					val deaths = j.longOrZero("deathCount")
					val chats = j.longOrZero("chatsCount")
					val playtime = TwoB2tApi.formatDuration(j.longOrZero("playtimeSeconds"))
					val monthPlaytime = TwoB2tApi.formatDuration(j.longOrZero("playtimeSecondsMonth"))
					val firstSeen = TwoB2tApi.formatTimestamp(j.strOrNull("firstSeen"))
					val lastSeen = TwoB2tApi.formatTimestamp(j.strOrNull("lastSeen"))
					val prio = if (j.boolOrFalse("prio")) "Yes" else "No"
					val kd = if (deaths > 0) String.format("%.2f", kills.toDouble() / deaths) else kills.toString()

					info(buildText {
						highlighted("2b2t Stats — $target\n")
						literal("Playtime: "); highlighted(playtime); literal(" (Month: $monthPlaytime)\n")
						literal("Joins: "); highlighted("$joins"); literal(" | Chats: "); highlighted("$chats"); literal(" | Prio: "); highlighted("$prio\n")
						literal("Kills: "); highlighted("$kills"); literal(" | Deaths: "); highlighted("$deaths"); literal(" | K/D: "); highlighted("$kd\n")
						literal("First Seen: "); highlighted(firstSeen); literal("\n")
						literal("Last Seen: "); highlighted(lastSeen)
					})
				}
				is ApiResult.NotFound -> warn("No 2b2t stats found for '$target'.")
				is ApiResult.Error -> warn(result.message)
			}
		}
	}
}

@Suppress("unused")
object SeenCommand : LambdaCommand(
	name = "seen",
	aliases = setOf("firstseen", "lastseen"),
	usage = "seen [player]",
	description = "Shows when a player was first and last seen on 2b2t",
	examples = listOf("seen", "seen hausemaster")
) {
	override fun CommandBuilder.create() {
		execute { runSeen(mc.session?.username) }
		required(string("player")) { playerArg ->
			suggests { _, builder -> suggestMatching(onlinePlayerNames(), builder) }
			execute { runSeen(playerArg().value()) }
		}
	}

	private fun runSeen(target: String?) {
		if (!requireEnabled() || target.isNullOrBlank()) return
		runIO {
			when (val result = TwoB2tApi.fetchJson("/seen?playerName=${TwoB2tApi.encodeParam(target)}")) {
				is ApiResult.Success -> {
					val firstSeen = TwoB2tApi.formatTimestamp(result.json.strOrNull("firstSeen"))
					val lastSeen = TwoB2tApi.formatTimestamp(result.json.strOrNull("lastSeen"))
					info(buildText {
						highlighted("$target\n")
						literal("First Seen: "); highlighted(firstSeen); literal("\n")
						literal("Last Seen: "); highlighted(lastSeen)
					})
				}
				is ApiResult.NotFound -> warn("Player '$target' has not been seen on 2b2t.")
				is ApiResult.Error -> warn(result.message)
			}
		}
	}
}

@Suppress("unused")
object PlaytimeCommand : LambdaCommand(
	name = "playtime",
	aliases = setOf("pt"),
	usage = "playtime [player]",
	description = "Shows total 2b2t playtime for a player",
	examples = listOf("playtime", "playtime hausemaster")
) {
	override fun CommandBuilder.create() {
		execute { runPlaytime(mc.session?.username) }
		required(string("player")) { playerArg ->
			suggests { _, builder -> suggestMatching(onlinePlayerNames(), builder) }
			execute { runPlaytime(playerArg().value()) }
		}
	}

	private fun runPlaytime(target: String?) {
		if (!requireEnabled() || target.isNullOrBlank()) return
		runIO {
			when (val result = TwoB2tApi.fetchJson("/playtime?playerName=${TwoB2tApi.encodeParam(target)}")) {
				is ApiResult.Success -> {
					val formatted = TwoB2tApi.formatDuration(result.json.longOrZero("playtimeSeconds"))
					info(buildText {
						highlighted(target); literal(" playtime: "); highlighted(formatted)
					})
				}
				is ApiResult.NotFound -> warn("No playtime found for '$target'.")
				is ApiResult.Error -> warn(result.message)
			}
		}
	}
}

@Suppress("unused")
object QueueCommand : LambdaCommand(
	name = "queue",
	aliases = setOf("q"),
	usage = "queue",
	description = "Shows current 2b2t regular and priority queue lengths",
	examples = listOf("queue")
) {
	override fun CommandBuilder.create() {
		execute {
			if (!requireEnabled()) return@execute
			runIO {
				when (val result = TwoB2tApi.fetchJson("/queue")) {
					is ApiResult.Success -> {
						val regular = result.json.longOrZero("regular")
						val prio = result.json.longOrZero("prio")
						info(buildText {
							highlighted("2b2t Queue: ")
							literal("Regular "); highlighted("$regular")
							literal(" | Priority "); highlighted("$prio")
						})
					}
					is ApiResult.NotFound -> warn("Queue data unavailable.")
					is ApiResult.Error -> warn(result.message)
				}
			}
		}
	}
}

@Suppress("unused")
object TopKillsCommand : LambdaCommand(
	name = "topkills",
	usage = "topkills",
	description = "Shows top 2b2t monthly killers",
	examples = listOf("topkills")
) {
	override fun CommandBuilder.create() {
		execute {
			if (!requireEnabled()) return@execute
			runIO {
				when (val result = TwoB2tApi.fetchJson("/kills/top/month")) {
					is ApiResult.Success -> {
						val players = result.json.getAsJsonArray("players") ?: return@runIO
						val limit = TwoB2tApi.topLimit.coerceAtMost(players.size())
						info(buildText {
							highlighted("2b2t Top Kills (Month)")
							for (i in 0 until limit) {
								val entry = players[i].asJsonObject
								val name = entry.strOrNull("playerName") ?: "Unknown"
								val count = entry.longOrZero("count")
								literal("\n${i + 1}. $name — "); highlighted("$count")
							}
						})
					}
					is ApiResult.NotFound -> warn("No leaderboard data available.")
					is ApiResult.Error -> warn(result.message)
				}
			}
		}
	}
}

@Suppress("unused")
object TopDeathsCommand : LambdaCommand(
	name = "topdeaths",
	usage = "topdeaths",
	description = "Shows top 2b2t monthly deaths",
	examples = listOf("topdeaths")
) {
	override fun CommandBuilder.create() {
		execute {
			if (!requireEnabled()) return@execute
			runIO {
				when (val result = TwoB2tApi.fetchJson("/deaths/top/month")) {
					is ApiResult.Success -> {
						val players = result.json.getAsJsonArray("players") ?: return@runIO
						val limit = TwoB2tApi.topLimit.coerceAtMost(players.size())
						info(buildText {
							highlighted("2b2t Top Deaths (Month)")
							for (i in 0 until limit) {
								val entry = players[i].asJsonObject
								val name = entry.strOrNull("playerName") ?: "Unknown"
								val count = entry.longOrZero("count")
								literal("\n${i + 1}. $name — "); highlighted("$count")
							}
						})
					}
					is ApiResult.NotFound -> warn("No leaderboard data available.")
					is ApiResult.Error -> warn(result.message)
				}
			}
		}
	}
}

@Suppress("unused")
object TopPlaytimeCommand : LambdaCommand(
	name = "topplaytime",
	aliases = setOf("toppt"),
	usage = "topplaytime",
	description = "Shows top 2b2t all-time playtime leaderboard",
	examples = listOf("topplaytime")
) {
	override fun CommandBuilder.create() {
		execute {
			if (!requireEnabled()) return@execute
			runIO {
				when (val result = TwoB2tApi.fetchJson("/playtime/top")) {
					is ApiResult.Success -> {
						val players = result.json.getAsJsonArray("players") ?: return@runIO
						val limit = TwoB2tApi.topLimit.coerceAtMost(players.size())
						info(buildText {
							highlighted("2b2t Top Playtime")
							for (i in 0 until limit) {
								val entry = players[i].asJsonObject
								val name = entry.strOrNull("playerName") ?: "Unknown"
								val time = TwoB2tApi.formatDuration(entry.longOrZero("playtimeSeconds"))
								literal("\n${i + 1}. $name — "); highlighted(time)
							}
						})
					}
					is ApiResult.NotFound -> warn("No leaderboard data available.")
					is ApiResult.Error -> warn(result.message)
				}
			}
		}
	}
}
