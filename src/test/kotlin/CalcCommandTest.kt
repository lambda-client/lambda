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

import com.lambda.command.commands.CalcCommand
import java.util.EmptyStackException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CalcCommandTest {
	private fun assertResult(expected: Double, expression: String, variables: Map<String, Double> = emptyMap()) =
		assertEquals(expected, CalcCommand.evaluate(expression, variables), 1e-9)

	@Test
	fun `operators follow precedence`() {
		assertResult(14.0, "2 + 3 * 4")
		assertResult(20.0, "(2 + 3) * 4")
		assertResult(1.0, "10 % 3")
		assertResult(2.5, "5 / 2")
		assertResult(5.0, "10 - 3 - 2")
	}

	@Test
	fun `powers are right associative and bind tighter than negation`() {
		assertResult(512.0, "2 ^ 3 ^ 2")
		assertResult(-4.0, "-2 ^ 2")
		assertResult(0.125, "2 ^ -3")
	}

	@Test
	fun `functions and constants`() {
		assertResult(4.0, "sqrt(16)")
		assertResult(3.0, "max(1, 3)")
		assertResult(1.0, "min(1, 3)")
		assertResult(3.0, "round(2.5)")
		assertResult(2.0, "floor(2.9)")
		assertResult(128.0, "2 * STACK")
		assertResult(3456.0, "dub")
		assertResult(1.5, ".5 + 1")
		assertResult(Math.PI, "pi")
	}

	@Test
	fun `variables are substituted`() {
		assertResult(100.0, "x / 8", mapOf("x" to 800.0))
	}

	@Test
	fun `invalid expressions fail with a handled exception`() {
		listOf("", "2 +", "(2", "2)", "foo", "foo(1)", "x", "sqrt()", "min(1)", "1.2.3", "2 $ 3", "1 / 0", "()", "*").forEach {
			val failure = runCatching { CalcCommand.evaluate(it) }.exceptionOrNull()
			val handled = failure is IllegalArgumentException || failure is ArithmeticException || failure is EmptyStackException
			assertTrue(handled, "'$it' gave $failure")
		}
	}
}
