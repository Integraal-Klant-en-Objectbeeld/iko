/*
 * Copyright 2026 Den Haag, Ritense, Rotterdam, Utrecht, the Netherlands.
 *
 * Licensed under EUPL, Version 1.2 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.ritense.iko

import com.fasterxml.jackson.module.kotlin.readValue
import com.ritense.iko.aggregateddataprofile.camel.ContainerParam
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import java.time.Instant
import java.util.Date

class ApplicationConfigTest {
    private val objectMapper = ApplicationConfig().objectMapper()

    @Test
    fun `round-trips a container param with a pageable`() {
        val param = ContainerParam(
            containerId = "pets",
            pageable = PageRequest.of(2, 10, Sort.by(Sort.Order.desc("name"))),
            filters = mapOf("ownerId" to "1"),
        )

        val json = objectMapper.writeValueAsString(param)
        val result: ContainerParam = objectMapper.readValue(json)

        assertThat(result).isEqualTo(param)
    }

    @Test
    fun `deserializes a container param without a pageable as unpaged`() {
        val result: ContainerParam = objectMapper.readValue("""{"containerId":"pets"}""")

        assertThat(result.pageable.isPaged).isFalse()
    }

    @Test
    fun `ignores unknown properties`() {
        val result: ContainerParam = objectMapper.readValue("""{"containerId":"pets","unknown":true}""")

        assertThat(result.containerId).isEqualTo("pets")
    }

    @Test
    fun `serializes dates in UTC with the configured format`() {
        val date = Date.from(Instant.parse("2026-01-02T03:04:05.678Z"))

        val json = objectMapper.writeValueAsString(date)

        assertThat(json).isEqualTo("\"2026-01-02T03:04:05.678Z\"")
    }

    @Test
    fun `serializes java time values as ISO strings`() {
        val json = objectMapper.writeValueAsString(Instant.parse("2026-01-02T03:04:05.678Z"))

        assertThat(json).isEqualTo("\"2026-01-02T03:04:05.678Z\"")
    }
}