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

package com.lambda.interaction.handler.handlers

import com.lambda.config.blocks.BuildConfig
import com.lambda.context.Automated
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.util.ClientTicks

internal object PacketLimitHandler {
	private val packetLimitMap = PacketType.entries.associateWith { LimitHandler() }

	init {
		listen<TickEvent.Pre>(priority = { Int.MAX_VALUE }) {
			val now = ClientTicks.now
			packetLimitMap.values.forEach { it.removeStale(now) }
		}
	}

	context(automated: Automated)
	fun availablePackets(packetType: PacketType): Int {
		val handler = packetLimitMap[packetType] ?: return 0
		handler.maxPacketsThisTimeframe = packetType.maxPacketsPerTimeframe(automated.buildConfig)
		handler.timeframe = automated.buildConfig.limitTimeframe
		handler.removeStale(ClientTicks.now)
		return (handler.maxPacketsThisTimeframe - handler.packetTicks.size).coerceAtLeast(0)
	}

	context(automated: Automated)
	fun canSendPackets(packetCount: Int, packetType: PacketType): Boolean =
		availablePackets(packetType) >= packetCount

	fun sentPackets(packetCount: Int, packetType: PacketType) {
		packetLimitMap[packetType]?.let { handler ->
			val now = ClientTicks.now
			repeat(packetCount) { handler.packetTicks.addLast(now) }
		}
	}

	private class LimitHandler {
		var maxPacketsThisTimeframe = 0
		var timeframe = 0
		val packetTicks = ArrayDeque<Long>()

		fun removeStale(now: Long) {
			if (timeframe <= 0) return
			while (packetTicks.isNotEmpty() && packetTicks.first() <= now - timeframe) {
				packetTicks.removeFirst()
			}
		}
	}
}

enum class PacketType(val maxPacketsPerTimeframe: BuildConfig.() -> Int) {
	PlayerAction({ actionLimit }),
	Interaction({ interactionLimit }),
	Inventory({ inventoryLimit })
}