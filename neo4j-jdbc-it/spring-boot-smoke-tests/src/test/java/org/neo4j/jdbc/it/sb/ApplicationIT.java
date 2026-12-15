/*
 * Copyright (c) 2023-2026 "Neo4j,"
 * Neo4j Sweden AB [https://neo4j.com]
 *
 * This file is part of Neo4j.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.neo4j.jdbc.it.sb;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.boot.micrometer.metrics.actuate.endpoint.MetricsEndpoint;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.test.web.servlet.client.StatusAssertions;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author Michael J. Simons
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import(Neo4jTestConfig.class)
@AutoConfigureRestTestClient
@TestPropertySource(properties = { "management.endpoints.jackson.isolated-json-mapper=false" })
public class ApplicationIT {

	@BeforeAll
	static void createData(@Autowired Neo4jHttpClient httpClient) {
		httpClient.executeQuery("MATCH (n) DETACH DELETE n", Map.of());
	}

	@Test
	void movieControllerShouldWork(@Autowired RestTestClient client) {

		var listOfMoviesType = new ParameterizedTypeReference<List<Movie>>() {
		};

		var movies = client.get()
			.uri("/movies")
			.exchange()
			.expectStatus()
			.isOk()
			.expectBody(listOfMoviesType)
			.returnResult()
			.getResponseBody();
		assertThat(movies).isEmpty();

		var title = "Alita: Battle Angel";
		createMovie(client, title).isCreated();
		createMovie(client, title).isOk();

		movies = client.get()
			.uri("/movies")
			.exchange()
			.expectStatus()
			.isOk()
			.expectBody(listOfMoviesType)
			.returnResult()
			.getResponseBody();
		assertThat(movies).containsExactly(new Movie(title));

		var metrics = getMetrics(client, "/actuator/metrics/org.neo4j.jdbc.connections");
		assertThat(metrics.getMeasurements()).hasSize(1);
		assertThat(metrics.getMeasurements().get(0).getValue()).isGreaterThanOrEqualTo(6.0);

		metrics = getMetrics(client, "/actuator/metrics/org.neo4j.jdbc.cached-translations");
		assertThat(metrics.getMeasurements()).hasSize(1);
		assertThat(metrics.getMeasurements().get(0).getValue()).isGreaterThanOrEqualTo(2);

		metrics = getMetrics(client, "/actuator/metrics/org.neo4j.jdbc.statements");
		assertThat(metrics.getMeasurements()).hasSize(1);
		assertThat(metrics.getMeasurements().get(0).getValue()).isZero();

		client.get().uri("/movies?fail=true").exchange().expectStatus().is5xxServerError();

		metrics = getMetrics(client, "/actuator/metrics/org.neo4j.jdbc.queries?tag=state:successful");
		assertThat(metrics.getMeasurements()).hasSize(3);
		assertThat(metrics.getMeasurements().get(0).getValue()).isEqualTo(5);

		metrics = getMetrics(client, "/actuator/metrics/org.neo4j.jdbc.queries?tag=state:failed");
		assertThat(metrics.getMeasurements()).hasSize(3);
		assertThat(metrics.getMeasurements().get(0).getValue()).isEqualTo(1);

		metrics = getMetrics(client, "/actuator/metrics/org.neo4j.jdbc.queries");
		assertThat(metrics.getMeasurements()).hasSize(3);
		assertThat(metrics.getMeasurements().get(0).getValue()).isEqualTo(6);
	}

	private static StatusAssertions createMovie(RestTestClient client, String title) {
		return client.post().uri("/movies").contentType(MediaType.TEXT_PLAIN).body(title).exchange().expectStatus();
	}

	private static MetricsEndpoint.MetricDescriptor getMetrics(RestTestClient client, String uri) {
		return client.get()
			.uri(uri)
			.exchange()
			.expectStatus()
			.isOk()
			.expectBody(MetricsEndpoint.MetricDescriptor.class)
			.returnResult()
			.getResponseBody();
	}

	@TestConfiguration
	static class JacksonAdditionalConfig {

		@Bean
		JsonMapperBuilderCustomizer jacksonCustomizer() {
			return builder -> builder
				.changeDefaultVisibility(v -> v.withCreatorVisibility(JsonAutoDetect.Visibility.NON_PRIVATE));
		}

	}

}
