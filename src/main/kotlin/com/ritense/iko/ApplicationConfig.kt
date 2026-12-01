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

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.MapperFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.databind.module.SimpleModule
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.ritense.iko.aggregateddataprofile.serializer.PageableDeserializer
import com.ritense.iko.aggregateddataprofile.serializer.PageableSerializer
import com.ritense.iko.camel.RestConfigurationRoute
import org.apache.camel.CamelContext
import org.apache.camel.ProducerTemplate
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.data.domain.Pageable
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.security.task.DelegatingSecurityContextAsyncTaskExecutor
import java.text.SimpleDateFormat
import java.util.TimeZone

@Configuration
class ApplicationConfig {
    /**
     * Jackson 2 mapper used by IKO's Camel/JQ pipeline (cache, container params, schemas, traces).
     *
     * Spring Boot 4 only auto-configures a Jackson 3 mapper, so IKO owns this one. It mirrors what Boot 3's
     * Jackson2ObjectMapperBuilder produced: well-known modules, Boot's default features, the Pageable
     * (de)serializers, and the `spring.jackson.date-format` / `time-zone` values from application.yml.
     */
    @Bean
    fun objectMapper(): ObjectMapper = jacksonObjectMapper()
        .findAndRegisterModules()
        .registerModule(
            SimpleModule()
                .addSerializer(Pageable::class.java, PageableSerializer())
                .addDeserializer(Pageable::class.java, PageableDeserializer()),
        )
        .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
        .disable(SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS)
        .disable(MapperFeature.DEFAULT_VIEW_INCLUSION)
        .setTimeZone(TimeZone.getTimeZone("UTC"))
        .setDateFormat(SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"))

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    fun restConfigurationRoute() = RestConfigurationRoute()

    @Bean
    fun producerTemplate(camelContext: CamelContext): ProducerTemplate = camelContext.createProducerTemplate()

    @Bean
    fun taskExecutor(): DelegatingSecurityContextAsyncTaskExecutor {
        val executor =
            ThreadPoolTaskExecutor().apply {
                maxPoolSize = 50
                setThreadNamePrefix("security-task-executor-")
                initialize()
            }
        return DelegatingSecurityContextAsyncTaskExecutor(executor)
    }
}