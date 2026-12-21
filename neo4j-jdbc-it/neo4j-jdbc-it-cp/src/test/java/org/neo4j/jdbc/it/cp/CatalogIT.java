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

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.Parameter;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.provider.MethodSource;
import org.neo4j.jdbc.Neo4jConnection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

@ParameterizedClass
@MethodSource("allProtocols")
class CatalogIT extends IntegrationTestBase {

	private static final String OTHER_DATABASE = "catalogit";

	@Parameter
	String protocol = "neo4j";

	CatalogIT() {
		super(null, false, true);
	}

	@BeforeAll
	void createOtherDatabase() throws SQLException {
		try (var connection = getConnection(); var stmt = connection.createStatement()) {
			stmt.execute("CREATE DATABASE %s IF NOT EXISTS WAIT".formatted(OTHER_DATABASE));
		}
	}

	@AfterAll
	void dropOtherDatabase() throws SQLException {
		// The container is reused by other tests that assert on the list of databases
		try (var connection = getConnection(); var stmt = connection.createStatement()) {
			stmt.execute("DROP DATABASE %s IF EXISTS WAIT".formatted(OTHER_DATABASE));
		}
	}

	@BeforeEach
	void createData() throws SQLException {
		try (var connection = getConnection(); var stmt = connection.createStatement()) {
			stmt.executeUpdate("CREATE (:InNeo4j {a: 1})");
			connection.setCatalog(OTHER_DATABASE);
			stmt.executeUpdate("MATCH (n) DETACH DELETE n");
			stmt.executeUpdate("CREATE (:InOther {b: 2})");
		}
	}

	@Test
	void shouldSwitchDatabase() throws SQLException {
		try (var connection = getConnection()) {
			assertThat(connection.getCatalog()).isEqualTo("neo4j");
			assertThat(labels(connection)).containsExactly("InNeo4j");

			connection.setCatalog(OTHER_DATABASE);

			assertThat(connection.getCatalog()).isEqualTo(OTHER_DATABASE);
			assertThat(connection.unwrap(Neo4jConnection.class).getDatabaseName()).isEqualTo(OTHER_DATABASE);
			assertThat(labels(connection)).containsExactly("InOther");

			connection.setCatalog("neo4j");

			assertThat(labels(connection)).containsExactly("InNeo4j");
		}
	}

	@Test
	void transactionsShouldTargetTheNewDatabase() throws SQLException {
		try (var connection = getConnection()) {
			connection.setCatalog(OTHER_DATABASE);
			connection.setAutoCommit(false);
			try (var stmt = connection.createStatement()) {
				stmt.executeUpdate("CREATE (:InOther {b: 3})");
			}
			connection.commit();
			connection.setAutoCommit(true);

			try (var stmt = connection.createStatement();
					var rs = stmt.executeQuery("MATCH (n:InOther) RETURN count(n)")) {
				assertThat(rs.next()).isTrue();
				assertThat(rs.getLong(1)).isEqualTo(2L);
			}
		}
	}

	@Test
	void metadataShouldFollowTheCatalog() throws SQLException {
		try (var connection = getConnection()) {
			assertThat(tables(connection, null)).contains("InNeo4j").doesNotContain("InOther");

			connection.setCatalog(OTHER_DATABASE);

			assertThat(tables(connection, null)).contains("InOther").doesNotContain("InNeo4j");
			assertThat(tables(connection, OTHER_DATABASE)).contains("InOther");
			// Other catalogs can still be inspected
			assertThat(tables(connection, "neo4j")).contains("InNeo4j").doesNotContain("InOther");

			connection.setCatalog("rodb");
			assertThat(connection.getMetaData().isReadOnly()).isTrue();
			connection.setCatalog("neo4j");
			assertThat(connection.getMetaData().isReadOnly()).isFalse();
		}
	}

	@Test
	void translationsShouldNotBeSharedAcrossCatalogs() throws SQLException {
		try (var connection = getConnection(true, false, "cacheSQLTranslations", "true")) {
			connection.setCatalog(OTHER_DATABASE);
			try (var stmt = connection.createStatement()) {
				stmt.execute("/*+ NEO4J FORCE_CYPHER */ CREATE (:Thing {b: 'other'})");
			}
			connection.setCatalog("neo4j");
			try (var stmt = connection.createStatement()) {
				stmt.execute("/*+ NEO4J FORCE_CYPHER */ CREATE (:Thing {a: 'neo4j'})");
			}

			assertThat(selectAllColumns(connection)).contains("a").doesNotContain("b");
			connection.setCatalog(OTHER_DATABASE);
			assertThat(selectAllColumns(connection)).contains("b").doesNotContain("a");
		}
	}

	@Test
	void shouldFailEagerlyOnUnknownDatabase() throws SQLException {
		try (var connection = getConnection()) {
			assertThatExceptionOfType(SQLException.class).isThrownBy(() -> connection.setCatalog("doesnotexist"));

			assertThat(connection.isClosed()).isFalse();
			assertThat(connection.getCatalog()).isEqualTo("neo4j");
			assertThat(labels(connection)).containsExactly("InNeo4j");
			// The metadata connection has been used for the probe, it must still be
			// usable
			assertThat(tables(connection, null)).contains("InNeo4j");
		}
	}

	@Test
	void shouldNotSwitchDuringTransaction() throws SQLException {
		try (var connection = getConnection()) {
			connection.setAutoCommit(false);
			try (var stmt = connection.createStatement()) {
				stmt.executeUpdate("CREATE (:InNeo4j {a: 2})");
			}

			assertThatExceptionOfType(SQLException.class).isThrownBy(() -> connection.setCatalog(OTHER_DATABASE))
				.withMessageContaining("unfinished transaction");

			connection.rollback();
			connection.setCatalog(OTHER_DATABASE);
			assertThat(connection.getCatalog()).isEqualTo(OTHER_DATABASE);
		}
	}

	@Test
	void shouldNotSwitchWhileAResultSetIsOpen() throws SQLException {
		try (var connection = getConnection(); var stmt = connection.createStatement()) {
			var rs = stmt.executeQuery("UNWIND range(1, 10) AS i RETURN i");
			assertThat(rs.next()).isTrue();

			assertThatExceptionOfType(SQLException.class).isThrownBy(() -> connection.setCatalog(OTHER_DATABASE))
				.withMessageContaining("open result set");
			assertThat(connection.getCatalog()).isEqualTo("neo4j");
			// The statement is unaffected
			assertThat(rs.next()).isTrue();
			assertThat(rs.getInt(1)).isEqualTo(2);

			rs.close();
			connection.setCatalog(OTHER_DATABASE);
			assertThat(connection.getCatalog()).isEqualTo(OTHER_DATABASE);
		}
	}

	@Test
	void shouldNotSwitchBeforeAnExecutedUpdateIsCommitted() throws SQLException {
		try (var connection = getConnection()) {
			try (var stmt = connection.createStatement()) {
				// A plain execute keeps the auto-commit transaction open until its result
				// set has been closed
				stmt.execute("CREATE (:InNeo4j {a: 3})");

				assertThatExceptionOfType(SQLException.class).isThrownBy(() -> connection.setCatalog(OTHER_DATABASE))
					.withMessageContaining("open result set");
			}

			connection.setCatalog(OTHER_DATABASE);
			assertThat(labels(connection)).containsExactly("InOther");
			connection.setCatalog("neo4j");
			try (var stmt = connection.createStatement();
					var rs = stmt.executeQuery("MATCH (n:InNeo4j) RETURN count(n)")) {
				assertThat(rs.next()).isTrue();
				assertThat(rs.getLong(1)).isEqualTo(2L);
			}
		}
	}

	private static List<String> labels(Connection connection) throws SQLException {
		var result = new ArrayList<String>();
		try (var stmt = connection.createStatement();
				var rs = stmt.executeQuery("CALL db.labels() YIELD label RETURN label ORDER BY label")) {
			while (rs.next()) {
				result.add(rs.getString(1));
			}
		}
		return result;
	}

	private static List<String> tables(Connection connection, String catalog) throws SQLException {
		var result = new ArrayList<String>();
		try (var rs = connection.getMetaData().getTables(catalog, null, "%", null)) {
			while (rs.next()) {
				result.add(rs.getString("TABLE_NAME"));
			}
		}
		return result;
	}

	private static List<String> selectAllColumns(Connection connection) throws SQLException {
		var result = new ArrayList<String>();
		try (var stmt = connection.createStatement(); var rs = stmt.executeQuery("SELECT * FROM Thing")) {
			var metaData = rs.getMetaData();
			for (int i = 1; i <= metaData.getColumnCount(); ++i) {
				result.add(metaData.getColumnName(i));
			}
		}
		return result;
	}

	@Override
	String getConnectionURL() {
		var neo4j = "neo4j".equals(this.protocol);
		return "jdbc:neo4j%s://%s:%d/neo4j".formatted(neo4j ? "" : ":" + this.protocol, this.neo4j.getHost(),
				this.neo4j.getMappedPort(neo4j ? 7687 : 7474));
	}

}
