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
package org.neo4j.jdbc.it.cp;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.IntStream;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.testcontainers.containers.ComposeContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Essentially hammering a cluster and getting back the results.
 */
@Testcontainers(disabledWithoutDocker = true)
@DisabledOnOs(OS.WINDOWS)
@DisabledInNativeImage // This does only check for something from the maven plugin for
						// GraalVM, which ofc is not there when the tests run to be
						// discovered
@DisabledIfSystemProperty(named = "native", matches = ".+", disabledReason = "Because $tools.")
@DisabledIfSystemProperty(named = "skipClusterIT", matches = ".+", disabledReason = "Because $tools.")
class ClusterIT {

	static final String USERNAME = "neo4j";
	static final String PASSWORD = "verysecret";

	/**
	 * Number of servers in the cluster, the last one being a secondary.
	 */
	static final int NUM_SERVERS = 4;

	@SuppressWarnings("resource")
	@Container
	protected static final ComposeContainer neo4jCluster = new ComposeContainer(
			new File("src/test/resources/cc/docker-compose.yml"))
		.withEnv(getClusterEnvironment())
		// Testcontainers can't resolve the image variable when pre-fetching images,
		// Docker Compose pulls missing images anyway
		.withPull(false)
		.withExposedService("server1", 7687, Wait.forListeningPort().withStartupTimeout(Duration.ofMinutes(5)))
		.withExposedService("server2", 7687, Wait.forListeningPort().withStartupTimeout(Duration.ofMinutes(5)))
		.withExposedService("server3", 7687, Wait.forListeningPort().withStartupTimeout(Duration.ofMinutes(5)))
		.withExposedService("server4", 7687, Wait.forListeningPort().withStartupTimeout(Duration.ofMinutes(5)));

	@BeforeAll
	@SuppressWarnings("squid:S2925") // Keeps me waiting on the phone…
	static void waitForClusterAndClearData() throws SQLException, InterruptedException {

		// Bolt being available on all servers does not mean that the cluster is ready:
		// Directly after the start, a server might not know the leader of the default
		// database yet and therefore can't route writes to it. Hence, all servers are
		// asked to clear the data, until all of them succeeded.
		var deadline = System.nanoTime() + Duration.ofMinutes(2).toNanos();
		for (var i = 1; i <= NUM_SERVERS; ++i) {
			var server = "server" + i;
			while (true) {
				try (var connection = getConnection(server); var stmt = connection.createStatement()) {
					stmt.execute("""
							MATCH (n)
							CALL {
								WITH n DETACH DELETE n
							} IN TRANSACTIONS OF 1000 ROWS""");
					break;
				}
				catch (SQLException ex) {
					if (System.nanoTime() > deadline) {
						throw ex;
					}
					Thread.sleep(Duration.ofSeconds(1).toMillis());
				}
			}
		}
	}

	@Test
	void writeAndReadsShouldWorkAgainstCluster() throws SQLException {

		int numNodes = 50;
		var executor = Executors.newWorkStealingPool();
		var futures = IntStream.rangeClosed(1, numNodes).mapToObj(i -> CompletableFuture.supplyAsync(() -> {
			try (var connection = getClusterConnection(true);
					var stmt = connection.prepareStatement("CREATE (a:Node {cnt: $1}) RETURN elementId(a) AS id")) {
				stmt.setInt(1, i);
				try (var result = stmt.executeQuery()) {
					result.next();
					return result.getString("id");
				}
			}
			catch (SQLException caught) {
				throw new RuntimeException(caught);
			}
		}, executor)).toArray(CompletableFuture[]::new);
		CompletableFuture.allOf(futures).join();
		try (var connection = getClusterConnection(false);
				var stmt = connection.createStatement();
				var result = stmt.executeQuery("MATCH (a:Node) RETURN a.cnt AS cnt")) {

			var properties = new HashSet<Integer>();
			while (result.next()) {
				properties.add(result.getInt("cnt"));
			}
			Assertions.assertThat(properties).hasSize(numNodes);
		}

	}

	/**
	 * The configuration in the compose file requires a calendar versioned Neo4j image, so
	 * the image used for all other integration tests is only used for the cluster, too,
	 * if it is one. Otherwise, the default image of the compose file is used.
	 * @return the environment for the compose file
	 */
	static Map<String, String> getClusterEnvironment() {

		var environment = new HashMap<String, String>();
		var image = System.getProperty("neo4j-jdbc.default-neo4j-image");
		if (image != null && image.startsWith("neo4j:20")) {
			environment.put("NEO4J_IMAGE", image.contains("-enterprise") ? image : image + "-enterprise");
		}
		return environment;
	}

	static Connection getClusterConnection(boolean rw) throws SQLException {

		return getConnection("server" + ThreadLocalRandom.current().nextInt(1, rw ? NUM_SERVERS : NUM_SERVERS + 1));
	}

	static Connection getConnection(String server) throws SQLException {

		var url = "jdbc:neo4j://%s:%d".formatted("localhost", neo4jCluster.getServicePort(server, 7687));
		var driver = DriverManager.getDriver(url);
		var properties = new Properties();
		properties.put("user", USERNAME);
		properties.put("password", PASSWORD);
		properties.put("timeout", "5000");
		return driver.connect(url, properties);
	}

}
