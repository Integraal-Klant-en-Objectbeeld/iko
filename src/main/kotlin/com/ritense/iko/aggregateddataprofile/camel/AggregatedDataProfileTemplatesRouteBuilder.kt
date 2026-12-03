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

package com.ritense.iko.aggregateddataprofile.camel

import com.ritense.iko.aggregateddataprofile.error.AggregatedDataProfileNotFound
import com.ritense.iko.aggregateddataprofile.repository.AggregatedDataProfileRepository
import com.ritense.iko.camel.IkoConstants.Headers.ADP_ENDPOINT_TRANSFORM_CONTEXT_HEADER
import com.ritense.iko.camel.IkoConstants.Headers.ADP_PROFILE_NAME_PARAM_HEADER
import com.ritense.iko.camel.IkoConstants.Headers.ADP_VERSION_PARAM_HEADER
import com.ritense.iko.camel.IkoConstants.Variables.ENDPOINT_TRANSFORM_CONTEXT_VARIABLE
import com.ritense.iko.camel.IkoConstants.Variables.IKO_CORRELATION_ID_VARIABLE
import com.ritense.iko.camel.IkoConstants.Variables.IKO_TRACE_ID_VARIABLE
import com.ritense.iko.camel.IkoConstants.Variables.PROFILE_NAME
import com.ritense.iko.camel.IkoConstants.Variables.PROFILE_VERSION
import com.ritense.iko.camel.IkoRouteHelper.Companion.GLOBAL_ERROR_HANDLER_CONFIGURATION
import com.ritense.iko.logging.MdcContextProcessor
import org.apache.camel.builder.RouteBuilder

/**
 * Entrypoint template shared by the public ADP REST route and the admin debug (test-run) route. Once the debug
 * run's `iko_trace_id` header has been copied into its variable, all `iko_*` headers are removed, so neither
 * client-supplied nor internal trace headers reach connector calls or upstream APIs.
 */
class AggregatedDataProfileTemplatesRouteBuilder(
    private val aggregatedDataProfileRepository: AggregatedDataProfileRepository,
) : RouteBuilder() {
    override fun configure() {
        routeTemplate("aggregated-data-profile-entrypoint")
            .templateParameter("fromUri")
            .templateParameter("routeId")
            .templateParameter("routeDescription")
            .templateParameter("testRun", "false")
            .from("{{fromUri}}")
            .routeId("{{routeId}}")
            .routeDescription("{{routeDescription}}")
            .routeConfigurationId(GLOBAL_ERROR_HANDLER_CONFIGURATION)
            .setProperty("testRun").simple("{{testRun}}", Boolean::class.java)
            .choice()
            .`when`(simple("\${exchangeProperty.testRun} == false"))
            .to("direct:aggregated-data-profile-container-params")
            .end()
            .setVariable(PROFILE_NAME, header(ADP_PROFILE_NAME_PARAM_HEADER))
            .setVariable(PROFILE_VERSION, header(ADP_VERSION_PARAM_HEADER))
            .setVariable(ENDPOINT_TRANSFORM_CONTEXT_VARIABLE, header(ADP_ENDPOINT_TRANSFORM_CONTEXT_HEADER))
            .setVariable(IKO_CORRELATION_ID_VARIABLE, simple("\${exchangeId}"))
            .removeHeaders("adp_*")
            .process { exchange ->
                val aggregatedDataProfileName = exchange.getVariable(PROFILE_NAME, String::class.java)!!
                val aggregatedDataProfileVersion = exchange.getVariable(PROFILE_VERSION, String::class.java)
                val aggregatedDataProfile =
                    when (exchange.getProperty("testRun", Boolean::class.java)) {
                        true -> {
                            exchange.setVariable(IKO_TRACE_ID_VARIABLE, exchange.`in`.getHeader(IKO_TRACE_ID_VARIABLE))

                            aggregatedDataProfileRepository
                                .findByNameAndVersion(aggregatedDataProfileName, aggregatedDataProfileVersion!!)
                        }

                        else ->
                            aggregatedDataProfileRepository
                                .findByNameAndIsActiveTrue(aggregatedDataProfileName)
                    } ?: throw AggregatedDataProfileNotFound(aggregatedDataProfileName)

                exchange.setVariable("aggregatedDataProfileId", aggregatedDataProfile.id)
            }
            .removeHeaders("iko_*")
            .process(MdcContextProcessor())
            .toD("direct:adp:\${variable.aggregatedDataProfileId}")
    }
}