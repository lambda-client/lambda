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

import java.nio.file.Files
import java.nio.file.Path

internal class Selection(private val filters: List<String>, private val quick: Boolean) {
	fun accepts(suite: Suite, scenario: Scenario): Boolean {
		val name = "${suite.name}/${scenario.name}"
		if (filters.isNotEmpty()) return filters.any { it in name }
		return !(quick && scenario.slow)
	}

	companion object {
		fun fromSystemProperties() = Selection(
			filters = System.getProperty("lambda.gametest.filter").orEmpty().split(',').map(String::trim).filter(String::isNotEmpty),
			quick = java.lang.Boolean.getBoolean("lambda.gametest.quick"),
		)
	}
}

internal class ScenarioRunner(private val bed: TestBed, private val selection: Selection) {
	private class Outcome(val name: String, val failure: String?, val ticks: Int, val millis: Long, val notes: String)

	private val outcomes = ArrayList<Outcome>()
	private var skipped = 0

	fun run(suites: List<Suite>) {
		for (suite in suites) {
			val selected = suite.scenarios.filter { selection.accepts(suite, it) }
			skipped += suite.scenarios.size - selected.size
			if (selected.isEmpty()) continue
			val prepared = attempt { bed.restore(); suite.setUp(bed) }
			for (scenario in selected) {
				outcomes += if (prepared != null) Outcome("${suite.name}/${scenario.name}", "suite set-up failed: $prepared", 0, 0, "")
				else run("${suite.name}/${scenario.name}", scenario)
			}
			attempt { bed.restore(); suite.tearDown(bed) }?.let { println("[gametest] ${suite.name} tear-down failed: $it") }
		}
	}

	private fun run(name: String, scenario: Scenario): Outcome {
		val startTicks = bed.ticks
		val startNanos = System.nanoTime()
		val failure = attempt { bed.restore() } ?: attempt { scenario.body(bed) }
		val outcome = Outcome(name, failure, bed.ticks - startTicks, (System.nanoTime() - startNanos) / 1_000_000, bed.takeNotes())
		println("[gametest] ${if (failure == null) "PASS" else "FAIL"} $name (${outcome.ticks} ticks, ${outcome.millis} ms)${failure?.let { ": $it" } ?: ""}")
		if (outcome.notes.isNotEmpty()) println("[gametest]      $name: ${outcome.notes}")
		return outcome
	}

	private fun attempt(block: () -> Unit): String? = try {
		block()
		null
	} catch (failure: Exception) {
		if (failure !is ScenarioFailure) failure.printStackTrace()
		failure.message ?: failure::class.simpleName ?: "unknown failure"
	}

	fun report(directory: Path?) {
		val failed = outcomes.filter { it.failure != null }
		println("[gametest] ${outcomes.size - failed.size} passed, ${failed.size} failed, $skipped skipped in ${outcomes.sumOf { it.millis } / 1000} s")
		failed.forEach { println("[gametest] FAILED ${it.name}: ${it.failure}") }
		directory?.let(::writeXml)
		expect(outcomes.isNotEmpty()) { "no scenario matched the filter" }
		expect(failed.isEmpty()) { "${failed.size} scenario(s) failed:\n" + failed.joinToString("\n") { "${it.name}: ${it.failure}" } }
	}

	private fun writeXml(directory: Path) {
		val xml = buildString {
			append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
			append("<testsuite name=\"lambda-gametest\" tests=\"${outcomes.size}\" failures=\"${outcomes.count { it.failure != null }}\" skipped=\"$skipped\" time=\"${outcomes.sumOf { it.millis } / 1000.0}\">\n")
			for (outcome in outcomes) {
				val suite = outcome.name.substringBefore('/')
				append("  <testcase classname=\"${escape(suite)}\" name=\"${escape(outcome.name.substringAfter('/'))}\" time=\"${outcome.millis / 1000.0}\">\n")
				outcome.failure?.let { append("    <failure message=\"${escape(it)}\"/>\n") }
				if (outcome.notes.isNotEmpty()) append("    <system-out>${escape(outcome.notes)}</system-out>\n")
				append("  </testcase>\n")
			}
			append("</testsuite>\n")
		}
		Files.createDirectories(directory)
		Files.writeString(directory.resolve("TEST-lambda-gametest.xml"), xml)
	}

	private fun escape(text: String) = text
		.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("\n", "&#10;")
}
