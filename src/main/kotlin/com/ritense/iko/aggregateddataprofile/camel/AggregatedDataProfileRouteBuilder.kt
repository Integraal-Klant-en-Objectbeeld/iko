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

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.ritense.iko.aggregateddataprofile.domain.AggregatedDataProfile
import com.ritense.iko.aggregateddataprofile.domain.Relation
import com.ritense.iko.aggregateddataprofile.error.TransformResultTypeUnsupportedError
import com.ritense.iko.cache.domain.toCacheable
import com.ritense.iko.cache.processor.CacheProcessor
import com.ritense.iko.camel.IkoConstants.Properties.RELATION_RELATION_PROPERTY_NAME_PROPERTY
import com.ritense.iko.camel.IkoConstants.Variables.AUTHORITIES
import com.ritense.iko.camel.IkoConstants.Variables.CONNECTOR_ID_VARIABLE
import com.ritense.iko.camel.IkoConstants.Variables.CONNECTOR_INSTANCE_TAG_VARIABLE
import com.ritense.iko.camel.IkoConstants.Variables.CONNECTOR_OPERATION_VARIABLE
import com.ritense.iko.camel.IkoConstants.Variables.CONNECTOR_TAG_VARIABLE
import com.ritense.iko.camel.IkoConstants.Variables.CONNECTOR_VERSION_VARIABLE
import com.ritense.iko.camel.IkoConstants.Variables.DEBUG_PRE_AGGREGATION_JSON_VARIABLE
import com.ritense.iko.camel.IkoConstants.Variables.DEBUG_PRE_RESULT_TRANSFORM_JSON_VARIABLE
import com.ritense.iko.camel.IkoConstants.Variables.ENDPOINT_TRANSFORM_CONTEXT_VARIABLE
import com.ritense.iko.camel.IkoConstants.Variables.ENDPOINT_TRANSFORM_RESULT_VARIABLE
import com.ritense.iko.camel.IkoRouteHelper
import com.ritense.iko.camel.IkoRouteHelper.Companion.GLOBAL_ERROR_HANDLER_CONFIGURATION
import com.ritense.iko.camel.TraceBodyJsonProcessor
import com.ritense.iko.connectors.error.ConnectorEndpointNotFound
import com.ritense.iko.connectors.error.ConnectorInstanceNotFound
import com.ritense.iko.connectors.repository.ConnectorEndpointRepository
import com.ritense.iko.connectors.repository.ConnectorInstanceRepository
import org.apache.camel.CamelContext
import org.apache.camel.builder.FlexibleAggregationStrategy
import org.apache.camel.builder.RouteBuilder
import org.apache.camel.component.jackson.JacksonConstants
import org.springframework.data.repository.findByIdOrNull

class AggregatedDataProfileRouteBuilder(
    private val camelContext: CamelContext,
    private val aggregatedDataProfile: AggregatedDataProfile,
    private val connectorInstanceRepository: ConnectorInstanceRepository,
    private val connectorEndpointRepository: ConnectorEndpointRepository,
    private val cacheProcessor: CacheProcessor,
    private val objectMapper: ObjectMapper,
) : RouteBuilder(camelContext) {

    override fun configure() {
        camelContext.globalOptions[JacksonConstants.ENABLE_TYPE_CONVERTER] = "true"

        // prepare relation variables
        val level1Relations = aggregatedDataProfile.level1Relations()

        val connectorInstance = requireNotNull(
            connectorInstanceRepository.findByIdOrNull(aggregatedDataProfile.connectorInstanceId),
        ) { ConnectorInstanceNotFound(aggregatedDataProfile.connectorInstanceId.toString()) }
        val connectorEndpoint = requireNotNull(
            connectorEndpointRepository.findByIdOrNull(aggregatedDataProfile.connectorEndpointId),
        ) { ConnectorEndpointNotFound(aggregatedDataProfile.connectorEndpointId.toString()) }

        val endpointTransformExpression = expression()
            .jq(aggregatedDataProfile.endpointTransform.expression)
            .variableName(ENDPOINT_TRANSFORM_CONTEXT_VARIABLE)
            .resultType(JsonNode::class.java)
            .end()

        val groupName = "group:adp:${aggregatedDataProfile.id}"

        // profile root route entrypoint
        from("direct:adp:${aggregatedDataProfile.id}")
            .routeId("adp:${aggregatedDataProfile.name}:${aggregatedDataProfile.version.value}:route-root")
            .group(groupName)
            .routeConfigurationId(GLOBAL_ERROR_HANDLER_CONFIGURATION)
            .routeDescription("[ADP Root]")
            .setVariable(
                AUTHORITIES,
                constant(aggregatedDataProfile.roles.asList()),
            )
            .to("direct:auth")
            .to("direct:adp:${aggregatedDataProfile.id}:endpoint-transform")
            .setVariable(CONNECTOR_ID_VARIABLE, constant(connectorInstance.connector.id))
            .setVariable(CONNECTOR_TAG_VARIABLE, constant(connectorInstance.connector.tag))
            .setVariable(CONNECTOR_VERSION_VARIABLE, constant(connectorInstance.connector.version.value))
            .setVariable(CONNECTOR_INSTANCE_TAG_VARIABLE, constant(connectorInstance.tag))
            .setVariable(CONNECTOR_OPERATION_VARIABLE, constant(connectorEndpoint.operation))
            .to(IkoRouteHelper.endpoint("validate"))
            .to(IkoRouteHelper.iko("config"))
            .to(IkoRouteHelper.transform())
            .process {
                cacheProcessor.checkCache(exchange = it, cacheable = aggregatedDataProfile.toCacheable())
            }
            .to(IkoRouteHelper.connector())
            .let {
                if (level1Relations.isNotEmpty()) {
                    // enrich root exchange with multicast routes from relations
                    it.process(TraceBodyJsonProcessor(objectMapper, DEBUG_PRE_AGGREGATION_JSON_VARIABLE))
                        .enrich("direct:multicast:${aggregatedDataProfile.id}", PairAggregator)
                } else {
                    it
                }
            }
            .process(TraceBodyJsonProcessor(objectMapper, DEBUG_PRE_RESULT_TRANSFORM_JSON_VARIABLE))
            // transform adp result
            .transform(jq(aggregatedDataProfile.resultTransform.expression))
            .process {
                // put final value into cache if relevant
                cacheProcessor.putCache(exchange = it, cacheable = aggregatedDataProfile.toCacheable())
            }
            .marshal().json()

        from("direct:adp:${aggregatedDataProfile.id}:endpoint-transform")
            .routeId("adp:${aggregatedDataProfile.name}:${aggregatedDataProfile.version.value}:endpoint-transform")
            .group(groupName)
            .routeConfigurationId(GLOBAL_ERROR_HANDLER_CONFIGURATION)
            .setVariable(ENDPOINT_TRANSFORM_RESULT_VARIABLE, endpointTransformExpression)
            .routeDescription("[ADP Endpoint Transform]")
            .process { exchange ->
                val endpointTransformResult: JsonNode? =
                    exchange.getVariable(ENDPOINT_TRANSFORM_RESULT_VARIABLE, JsonNode::class.java)

                when (endpointTransformResult) {
                    is ObjectNode -> endpointTransformResult.forEachEntry { key, value ->
                        exchange.getIn().setHeader(key, value.asText())
                    }

                    null -> return@process

                    else -> throw TransformResultTypeUnsupportedError(
                        type = endpointTransformResult::class.java.simpleName,
                    )
                }
            }

        // create multicast and build routes for relations
        if (level1Relations.isNotEmpty()) {
            var multicast = from("direct:multicast:${aggregatedDataProfile.id}")
                .routeId("adp:${aggregatedDataProfile.name}:${aggregatedDataProfile.version.value}:multicast")
                .group(groupName)
                .multicast(MapAggregator)
                .parallelProcessing()

            level1Relations.forEach { relation ->
                // build route for child relation
                buildRelationRoute(relation, groupName)
                // invoke relation route as multicast
                multicast = multicast.to("direct:relation_${relation.id}")
            }

            multicast.end()
        }
    }

    private fun buildRelationRoute(currentRelation: Relation, groupName: String) {
        val relations = currentRelation.aggregatedDataProfile.relationsOf(currentRelation.id)
        val connectorInstance = connectorInstanceRepository.findById(currentRelation.connectorInstanceId)
            .orElseThrow { NoSuchElementException("Connector instance not found") }
        val connectorEndpoint = connectorEndpointRepository.findById(currentRelation.connectorEndpointId)
            .orElseThrow { NoSuchElementException("Connector endpoint not found") }

        val sourceToEndpointTransformExpression = expression()
            .jq(currentRelation.endpointTransform.expression)
            .variableName(ENDPOINT_TRANSFORM_CONTEXT_VARIABLE)
            .resultType(JsonNode::class.java)
            .end()

        from("direct:relation_${currentRelation.id}")
            .routeId("relation:${currentRelation.propertyName}:root")
            .group(groupName)
            .routeConfigurationId(GLOBAL_ERROR_HANDLER_CONFIGURATION)
            .routeDescription("[${aggregatedDataProfile.name}] <-- [${currentRelation.propertyName}]")
            .removeHeaders("*")
            .removeVariable(ENDPOINT_TRANSFORM_RESULT_VARIABLE)
            .process { exchange ->
                val endpointTransformContext =
                    exchange.getVariable(ENDPOINT_TRANSFORM_CONTEXT_VARIABLE, ObjectNode::class.java)
                val body = exchange.message.getBody(JsonNode::class.java)
                val updatedContext = endpointTransformContext!!.deepCopy().set<JsonNode>("source", body)
                exchange.setVariable(ENDPOINT_TRANSFORM_CONTEXT_VARIABLE, updatedContext)
            }
            .setVariable(ENDPOINT_TRANSFORM_RESULT_VARIABLE, sourceToEndpointTransformExpression)
            .setVariable("relationId", constant(currentRelation.id))
            .marshal().json()
            .choice()
            .`when` { ex -> ex.getVariable(ENDPOINT_TRANSFORM_RESULT_VARIABLE, JsonNode::class.java)!!.isArray }
            .to("direct:relation:${currentRelation.id}:array")
            .`when` { ex -> ex.getVariable(ENDPOINT_TRANSFORM_RESULT_VARIABLE, JsonNode::class.java)!!.isObject }
            .to("direct:relation:${currentRelation.id}:map")
            .otherwise()
            .throwException(
                TransformResultTypeUnsupportedError(),
            )
            .endChoice()

        from("direct:relation:${currentRelation.id}:map")
            .routeId("relation:${currentRelation.propertyName}:map")
            .group(groupName)
            .routeConfigurationId(GLOBAL_ERROR_HANDLER_CONFIGURATION)
            .routeDescription("Endpoint mapping (Map): [${currentRelation.propertyName}]")
            .process {
                it.getVariable(ENDPOINT_TRANSFORM_RESULT_VARIABLE, ObjectNode::class.java)!!.forEachEntry { key, value ->
                    it.getIn().setHeader(key, value.asText())
                }
            }
            .to("direct:relation:${currentRelation.id}:loop")
            .process(TraceBodyJsonProcessor(objectMapper, DEBUG_PRE_RESULT_TRANSFORM_JSON_VARIABLE))
            .transform(jq(currentRelation.resultTransform.expression))
            .unmarshal().json()

        from("direct:relation:${currentRelation.id}:array")
            .routeId("relation:${currentRelation.propertyName}:array")
            .group(groupName)
            .routeConfigurationId(GLOBAL_ERROR_HANDLER_CONFIGURATION)
            .routeDescription("Endpoint mapping (List): [${currentRelation.propertyName}]")
            .split(
                variable(ENDPOINT_TRANSFORM_RESULT_VARIABLE),
                FlexibleAggregationStrategy<JsonNode>()
                    .pick(body())
                    .castAs(JsonNode::class.java)
                    .accumulateInCollection(ArrayList::class.java),
            )
            .parallelProcessing()
            .process { ex ->
                ex.getIn().getBody(ObjectNode::class.java)!!.forEachEntry { key, value ->
                    ex.getIn().setHeader(key, value.asText())
                }
            }
            .to("direct:relation:${currentRelation.id}:loop") // Executes the relation route
            .end()
            .process(TraceBodyJsonProcessor(objectMapper, DEBUG_PRE_RESULT_TRANSFORM_JSON_VARIABLE))
            .transform(jq(currentRelation.resultTransform.expression))
            .unmarshal().json()

        // Executes each relation route
        from("direct:relation:${currentRelation.id}:loop")
            .routeId("relation:${currentRelation.propertyName}:loop")
            .group(groupName)
            .routeConfigurationId(GLOBAL_ERROR_HANDLER_CONFIGURATION)
            .routeDescription("[${currentRelation.propertyName}] --> Endpoint")
            .unmarshal().json()
            .setVariable(CONNECTOR_ID_VARIABLE, constant(connectorInstance.connector.id))
            .setVariable(CONNECTOR_TAG_VARIABLE, constant(connectorInstance.connector.tag))
            .setVariable(CONNECTOR_VERSION_VARIABLE, constant(connectorInstance.connector.version.value))
            .setVariable(CONNECTOR_INSTANCE_TAG_VARIABLE, constant(connectorInstance.tag))
            .setVariable(CONNECTOR_OPERATION_VARIABLE, constant(connectorEndpoint.operation))
            .setVariable(RELATION_RELATION_PROPERTY_NAME_PROPERTY, constant(currentRelation.propertyName))
            .to(IkoRouteHelper.endpoint("validate"))
            .to(IkoRouteHelper.iko("config"))
            .to(IkoRouteHelper.transform())
            .process {
                cacheProcessor.checkCache(exchange = it, cacheable = currentRelation.toCacheable())
            }
            .choice()
            // cacheHit_<id> is only set when caching is enabled; treat a missing value as a cache miss.
            .`when` { ex -> ex.getVariable("cacheHit_${currentRelation.id}", Boolean::class.java) != true }
            .to(IkoRouteHelper.connector())
            .process {
                cacheProcessor.putCache(exchange = it, cacheable = currentRelation.toCacheable())
            }
            .end()
            .removeVariable(ENDPOINT_TRANSFORM_RESULT_VARIABLE)
            .let {
                if (relations.isNotEmpty()) {
                    it.process(TraceBodyJsonProcessor(objectMapper, DEBUG_PRE_AGGREGATION_JSON_VARIABLE))
                        .enrich("direct:multicast:${currentRelation.id}", PairAggregator)
                } else {
                    it
                }
            }

        if (relations.isNotEmpty()) {
            // create new multicast processor
            var multicast = from("direct:multicast:${currentRelation.id}")
                .routeId("relation:${currentRelation.id}:multicast")
                .group(groupName)
                .multicast(MapAggregator)
                .parallelProcessing()

            relations.forEach { relation ->
                // build route for child relation
                buildRelationRoute(relation, groupName)
                // invoke relation route as multicast
                multicast = multicast.to("direct:relation_${relation.id}")
            }

            multicast.end()
        }
    }
}