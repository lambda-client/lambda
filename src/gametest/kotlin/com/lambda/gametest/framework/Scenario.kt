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

package com.lambda.gametest.framework

internal class Scenario(val name: String, val slow: Boolean, val body: TestBed.() -> Unit)

internal class Suite(
	val name: String,
	val scenarios: List<Scenario>,
	val setUp: TestBed.() -> Unit,
	val tearDown: TestBed.() -> Unit,
)

internal class SuiteBuilder {
	private val scenarios = ArrayList<Scenario>()
	private var setUp: TestBed.() -> Unit = {}
	private var tearDown: TestBed.() -> Unit = {}

	fun setUp(block: TestBed.() -> Unit) {
		setUp = block
	}

	fun tearDown(block: TestBed.() -> Unit) {
		tearDown = block
	}

	fun scenario(name: String, slow: Boolean = false, body: TestBed.() -> Unit) {
		require(scenarios.none { it.name == name }) { "Duplicate scenario $name" }
		scenarios += Scenario(name, slow, body)
	}

	fun build(name: String) = Suite(name, scenarios, setUp, tearDown)
}

internal fun suite(name: String, build: SuiteBuilder.() -> Unit): Suite = SuiteBuilder().apply(build).build(name)

internal class ScenarioFailure(message: String) : RuntimeException(message)

internal fun fail(message: String): Nothing = throw ScenarioFailure(message)

internal inline fun expect(condition: Boolean, message: () -> String) {
	if (!condition) fail(message())
}
