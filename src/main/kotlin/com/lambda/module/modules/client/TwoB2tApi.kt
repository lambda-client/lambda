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

package com.lambda.module.modules.client

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.lambda.config.settings.numeric.intSetting
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Suppress("unused")
object TwoB2tApi : Module(
	name = "2b2tAPI",
	description = "Connects to api.2b2t.vc for 2b2t stats, queue, seen, playtime, and leaderboard commands",
	tag = ModuleTag.CLIENT,
	enabledByDefault = true
) {
	private const val BASE_URL = "https://api.2b2t.vc"

	val topLimit by intSetting("Top Limit", 5, 1..20, 1, "How many players to display in leaderboard commands")

	private val httpClient: HttpClient = HttpClient.newBuilder()
		.connectTimeout(Duration.ofSeconds(8))
		.build()

	private val dateFormatter: DateTimeFormatter =
		DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

	sealed class ApiResult {
		data class Success(val json: JsonObject) : ApiResult()
		data class NotFound(val message: String) : ApiResult()
		data class Error(val message: String) : ApiResult()
	}

	fun fetchJson(path: String): ApiResult {
		return try {
			val request = HttpRequest.newBuilder()
				.uri(URI.create("$BASE_URL$path"))
				.timeout(Duration.ofSeconds(10))
				.header("User-Agent", "Lambda-2b2tAPI")
				.header("Accept", "application/json")
				.GET()
				.build()

			val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
			when (response.statusCode()) {
				200 -> {
					val body = response.body().trim()
					if (body.isEmpty()) return ApiResult.NotFound("No data returned.")
					val parsed: JsonElement = JsonParser.parseString(body)
					if (!parsed.isJsonObject) return ApiResult.Error("Unexpected response format.")
					ApiResult.Success(parsed.asJsonObject)
				}
				204, 404 -> ApiResult.NotFound("Player or data not found.")
				429 -> ApiResult.Error("Rate limited by api.2b2t.vc. Try again in a moment.")
				else -> ApiResult.Error("API returned HTTP ${response.statusCode()}.")
			}
		} catch (e: Exception) {
			ApiResult.Error("Request failed: ${e.message ?: e.javaClass.simpleName}")
		}
	}

	fun encodeParam(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

	fun formatDuration(totalSeconds: Long): String {
		if (totalSeconds <= 0L) return "0m"
		val days = totalSeconds / 86400
		val hours = (totalSeconds % 86400) / 3600
		val minutes = (totalSeconds % 3600) / 60
		return buildString {
			if (days > 0) append("${days}d ")
			if (hours > 0 || days > 0) append("${hours}h ")
			append("${minutes}m")
		}.trim()
	}

	fun formatTimestamp(iso: String?): String {
		if (iso.isNullOrBlank()) return "Unknown"
		return runCatching {
			dateFormatter.format(Instant.parse(iso))
		}.getOrDefault(iso)
	}
}
