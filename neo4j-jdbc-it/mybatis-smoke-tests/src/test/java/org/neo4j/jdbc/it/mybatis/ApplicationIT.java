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
package org.neo4j.jdbc.it.mybatis;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.test.web.servlet.client.StatusAssertions;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author Michael J. Simons
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import(Neo4jTestConfig.class)
@AutoConfigureRestTestClient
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
		assertThat(movies).containsExactly(new Movie(title, new BigDecimal("123.5")));
	}

	private static StatusAssertions createMovie(RestTestClient client, String title) {
		return client.post().uri("/movies").contentType(MediaType.TEXT_PLAIN).body(title).exchange().expectStatus();
	}

}
