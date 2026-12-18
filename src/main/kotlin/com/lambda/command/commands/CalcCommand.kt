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

import com.lambda.Lambda.mc
import com.lambda.brigadier.CommandResult.Companion.failure
import com.lambda.brigadier.CommandResult.Companion.success
import com.lambda.brigadier.argument.greedyString
import com.lambda.brigadier.argument.value
import com.lambda.brigadier.executeWithResult
import com.lambda.brigadier.required
import com.lambda.command.LambdaCommand
import com.lambda.util.CommunicationUtils.info
import com.lambda.util.extension.CommandBuilder
import net.objecthunter.exp4j.ExpressionBuilder
import net.objecthunter.exp4j.function.Function
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.EmptyStackException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

@Suppress("unused")
object CalcCommand : LambdaCommand(
	name = "calc",
	aliases = setOf("calculator"),
	usage = "calc <expression>",
	description = "Calculates a math expression. Supports x, y, z, pi, e, stack, shulker and dub"
) {
	private const val DECIMALS = 6

	private val CONSTANTS =
		mapOf(
			"stack" to 64.0,
			"shulker" to 1728.0,
			"dub" to 3456.0
		)

	private val FUNCTIONS =
		listOf(
			function("round", 1) { it[0].roundToLong().toDouble() },
			function("min", 2) { min(it[0], it[1]) },
			function("max", 2) { max(it[0], it[1]) }
		)

	override fun CommandBuilder.create() {
		required(greedyString("expression")) { expression ->
			executeWithResult {
				val expression = expression().value()
				val result =
					try {
						evaluate(expression, playerVariables())
					} catch (e: IllegalArgumentException) {
						return@executeWithResult failure(e.message ?: "Invalid expression")
					} catch (e: ArithmeticException) {
						return@executeWithResult failure(e.message ?: "Invalid expression")
					} catch (e: EmptyStackException) {
						return@executeWithResult failure("Invalid expression")
					}
				if (!result.isFinite()) return@executeWithResult failure("The result is not a finite number")
				info("$expression = ${format(result)}")
				return@executeWithResult success()
			}
		}
	}

	fun evaluate(expression: String, variables: Map<String, Double> = emptyMap()): Double {
		val values = CONSTANTS + variables
		return ExpressionBuilder(expression.lowercase())
			.functions(FUNCTIONS)
			.variables(values.keys)
			.build()
			.setVariables(values)
			.evaluate()
	}

	private fun function(name: String, arguments: Int, body: (DoubleArray) -> Double) =
		object : Function(name, arguments) {
			override fun apply(vararg args: Double) = body(args)
		}

	private fun playerVariables(): Map<String, Double> {
		val player = mc.player ?: return emptyMap()
		return mapOf("x" to player.x, "y" to player.y, "z" to player.z)
	}

	private fun format(value: Double): String {
		val rounded = BigDecimal(value).setScale(DECIMALS, RoundingMode.HALF_UP)
		if (rounded.signum() == 0) return "0"
		return rounded.stripTrailingZeros().toPlainString()
	}
}
