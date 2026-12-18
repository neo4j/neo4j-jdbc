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
package org.neo4j.jdbc.translator.impl;

import java.io.File;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.logging.Logger;
import java.util.stream.Stream;

import org.jooq.SQLDialect;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicContainer;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.neo4j.cypherdsl.core.StatementCatalog;
import org.neo4j.cypherdsl.parser.CypherParser;
import org.neo4j.jdbc.translator.spi.Translator;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.neo4j.Neo4jContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@TestInstance(Lifecycle.PER_CLASS)
public class TckIT {

	private static final Object DUMMY_PARAMETER_VALUE = "1";

	@SuppressWarnings("resource") // On purpose to reuse this
	private final Neo4jContainer neo4j;

	private Connection connection;

	TckIT() {
		var dockerImageName = System.getProperty("neo4j-jdbc.default-neo4j-image");
		if (dockerImageName == null || !DockerClientFactory.instance().isDockerAvailable()) {
			this.neo4j = null;
		}
		else {
			this.neo4j = new Neo4jContainer(DockerImageName.parse(dockerImageName).asCompatibleSubstituteFor("neo4j"))
				.withEnv("NEO4J_ACCEPT_LICENSE_AGREEMENT", "yes")
				.waitingFor(Neo4jContainer.WAIT_FOR_BOLT)
				.withReuse(true);
		}
	}

	@BeforeAll
	void startNeo4j() throws SQLException {
		if (this.neo4j == null) {
			return;
		}
		this.neo4j.start();

		var url = "jdbc:neo4j://%s:%d".formatted(this.neo4j.getHost(), this.neo4j.getMappedPort(7687));
		this.connection = DriverManager.getConnection(url, "neo4j", this.neo4j.getAdminPassword());

	}

	@AfterAll
	void closeConnection() throws SQLException {
		if (this.connection == null) {
			return;
		}
		this.connection.close();
	}

	@TestFactory
	Stream<DynamicContainer> tck() {

		var path = ClassLoader.getSystemResource("simple.adoc").getPath();
		var parentFolder = new File(path).getParentFile();
		if (!parentFolder.isDirectory()) {
			return Stream.empty();
		}

		var files = parentFolder.listFiles(f -> f.getName().toLowerCase().endsWith(".adoc"));
		if (files == null) {
			return Stream.empty();
		}

		return Arrays.stream(files).map(file -> {
			var tests = TestUtils.getTestData(file.toPath())
				.stream()
				.map(t -> DynamicTest.dynamicTest(
						Optional.ofNullable(t.name()).filter(Predicate.not(String::isBlank)).orElse(t.id()),
						() -> assertThatSqlIsTranslatedAsExpected(t.sql(), t.cypher(), t.tableMappings(),
								t.joinColumnsMappings(), t.prettyPrint(), t.forceDefaults(), t.databaseMetaData())))
				.toList();
			return DynamicContainer.dynamicContainer(file.getName(), tests);
		});
	}

	void assertThatSqlIsTranslatedAsExpected(String sql, String expected, Map<String, String> tableMappings,
			Map<String, String> join_columns_mappings, boolean prettyPrint, boolean forceDefaults,
			DatabaseMetaData databaseMetaData) {

		Translator translator;
		if (forceDefaults) {
			translator = SqlToCypher.defaultTranslator();

		}
		else {
			translator = SqlToCypher.with(SqlToCypherConfig.builder()
				.withPrettyPrint(prettyPrint)
				.withAlwaysEscapeNames(!prettyPrint)
				.withTableToLabelMappings(tableMappings)
				.withJoinColumnsToTypeMappings(join_columns_mappings)
				.build());
		}
		var cypher = translator.translate(sql, databaseMetaData);
		assertThat(cypher).isEqualTo(expected);
		assertExecutesWithoutWarnings(cypher);
	}

	void assertExecutesWithoutWarnings(String cypher) {
		if (this.connection == null) {
			Logger.getLogger(TckIT.class.getName())
				.warning("Not executing translated Cypher as no connection is available");
			return;
		}

		var catalog = CypherParser.parse(cypher).getCatalog();
		try {
			createTokens(catalog);

			var warnings = new ArrayList<String>();
			execute("EXPLAIN " + cypher, catalog, warnings);
			execute(cypher, catalog, warnings);
			assertThat(warnings).as("Warnings for `%s`", cypher).isEmpty();
		}
		catch (SQLException ex) {
			fail("Could not execute `%s`: %s".formatted(cypher, describe(ex)), ex);
		}
	}

	private void createTokens(StatementCatalog catalog) throws SQLException {
		try {
			this.connection.setAutoCommit(false);
			createTokens("db.createLabel", catalog.getNodeLabels().stream().map(StatementCatalog.Token::value));
			createTokens("db.createRelationshipType",
					catalog.getRelationshipTypes().stream().map(StatementCatalog.Token::value));
			createTokens("db.createProperty", catalog.getProperties().stream().map(StatementCatalog.Property::name));
		}
		finally {
			this.connection.commit();
		}
	}

	private void createTokens(String procedure, Stream<String> tokens) throws SQLException {
		var values = tokens.distinct().toList();
		if (values.isEmpty()) {
			return;
		}
		try (var stmt = this.connection.prepareStatement("UNWIND $1 AS token CALL %s(token)".formatted(procedure))) {
			stmt.setObject(1, values);
			stmt.execute();
		}
	}

	private void execute(String cypher, StatementCatalog catalog, List<String> warnings) throws SQLException {
		this.connection.setAutoCommit(false);
		try (var stmt = prepare(cypher, catalog); var rs = stmt.executeQuery()) {
			boolean hasRow;
			do {
				hasRow = rs.next();
				for (SQLWarning warning = rs.getWarnings(); warning != null; warning = warning.getNextWarning()) {
					warnings.add("%s: %s".formatted(warning.getSQLState(), warning.getMessage()));
				}
				rs.clearWarnings();
			}
			while (hasRow);
		}
		finally {
			this.connection.rollback();
		}
	}

	private static String describe(SQLException ex) {

		// As the tests are patched into the named module of the translator, the package
		// {@code org.neo4j.jdbc} of the driver is not accessible at runtime
		// javac counts a package as existing if it has classes or a subpackage that does.
		// This module is org.neo4j.jdbc.translator.impl,
		// so the "parent" org.neo4j.jdbc counts as part of it. javac never checks the
		// classpath, where GqlStatusObject actually is (instead of on the module path,

		var result = new StringBuilder("[%s] %s".formatted(ex.getSQLState(), ex.getMessage()));
		try {
			var gqlStatusObject = Class.forName("org.neo4j.jdbc.GqlStatusObject");
			var causeMethod = gqlStatusObject.getMethod("cause");
			var gqlStatusMethod = gqlStatusObject.getMethod("gqlStatus");
			var statusDescriptionMethod = gqlStatusObject.getMethod("statusDescription");
			Object current = ex;
			while (gqlStatusObject.isInstance(current)) {
				var cause = ((Optional<?>) causeMethod.invoke(current)).orElse(null);
				if (cause != null) {
					result.append(" <- [%s] %s".formatted(gqlStatusMethod.invoke(cause),
							statusDescriptionMethod.invoke(cause)));
				}
				current = cause;
			}
		}
		catch (ReflectiveOperationException ignored) {
			// Just the message then
		}
		return result.toString();
	}

	@Test
	void unknownTokensShouldNotCauseWarnings() {
		assumeConnection();
		assertThatNoException().isThrownBy(() -> assertExecutesWithoutWarnings(
				"MATCH (n:NotThere)-[r:NOT_THERE_EITHER]->(m) WHERE n.notThere = $1 RETURN r.notThere, m.notThere"));
	}

	@Test
	void warningsShouldBeDetected() {
		assumeConnection();
		assertThatExceptionOfType(AssertionError.class)
			.isThrownBy(() -> assertExecutesWithoutWarnings("MATCH (n) RETURN id(n)"))
			.withMessageContaining("01N01");
	}

	@Test
	void warningsOfAllRowsShouldBeCollected() throws SQLException {
		assumeConnection();
		// The label is never created, and the warning is reported with the only batch of
		// the result and therefore visible only on the first of its three rows
		var cypher = "UNWIND range(1, 3) AS i OPTIONAL MATCH (n:NeverCreatedByTheTck) RETURN i, n";
		var warnings = new ArrayList<String>();

		execute(cypher, CypherParser.parse(cypher).getCatalog(), warnings);

		assertThat(warnings).singleElement().asString().startsWith("01N50: ");
	}

	@Test
	void epochShouldBeComputedForAllTemporalTypes() throws SQLException {
		assumeConnection();
		var cypher = SqlToCypher.defaultTranslator().translate("""
				SELECT
				    EXTRACT(EPOCH FROM TIMESTAMP '1970-01-01 00:00:00.5') AS local,
				    EXTRACT(EPOCH FROM TIMESTAMP WITH TIME ZONE '1970-01-01 01:00:00.5+01:00') AS zoned,
				    EXTRACT(EPOCH FROM DATE '1970-01-02') AS date,
				    EXTRACT(EPOCH FROM TIMESTAMP '2024-03-09 07:05:04.25') AS recent
				""");
		try (var stmt = this.connection.createStatement(); var rs = stmt.executeQuery(cypher)) {
			assertThat(rs.next()).isTrue();
			assertThat(rs.getDouble("local")).isEqualTo(0.5);
			assertThat(rs.getDouble("zoned")).isEqualTo(0.5);
			assertThat(rs.getDouble("date")).isEqualTo(86400.0);
			assertThat(rs.getDouble("recent")).isEqualTo(1709967904.25);
		}
	}

	@Test
	void sourcesOfSubqueriesShouldBeIndependent() throws SQLException {
		assumeConnection();
		var cypher = SqlToCypher.defaultTranslator()
			.translate("SELECT (SELECT count(*) FROM Person_ACTED_IN_Movie r, Person_ACTED_IN_Movie s) AS c");
		this.connection.setAutoCommit(false);
		try (var stmt = this.connection.createStatement()) {
			stmt.executeUpdate("CREATE (:Person)-[:ACTED_IN]->(:Movie)");
			long relationships;
			try (var rs = stmt.executeQuery("MATCH (:Person)-[r:ACTED_IN]->(:Movie) RETURN count(r) AS n")) {
				assertThat(rs.next()).isTrue();
				relationships = rs.getLong("n");
			}
			// The cross product contains each relationship paired with itself, too
			try (var rs = stmt.executeQuery(cypher)) {
				assertThat(rs.next()).isTrue();
				assertThat(rs.getLong("c")).isEqualTo(relationships * relationships);
			}
		}
		finally {
			this.connection.rollback();
		}
	}

	@Test
	void toTimestampShouldKeepTheOffsetInPostgreSQL() throws SQLException {
		assumeConnection();
		var cypher = SqlToCypher.with(SqlToCypherConfig.builder().withSqlDialect(SQLDialect.POSTGRES).build())
			.translate("SELECT to_timestamp('2024-01-02 12:13:14 +01:00', 'YYYY-MM-DD HH24:MI:SS TZH:TZM') AS ts");
		try (var stmt = this.connection.createStatement(); var rs = stmt.executeQuery(cypher)) {
			assertThat(rs.next()).isTrue();
			assertThat(rs.getObject("ts", OffsetDateTime.class))
				.isEqualTo(OffsetDateTime.parse("2024-01-02T12:13:14+01:00"));
		}
	}

	@Test
	void errorsShouldBeDetected() {
		assumeConnection();
		assertThatExceptionOfType(AssertionError.class)
			.isThrownBy(() -> assertExecutesWithoutWarnings("RETURN percentileCont(1)"))
			.withMessageContaining("42I13");
	}

	private void assumeConnection() {
		assumeTrue(this.connection != null, "No connection to Neo4j available");
	}

	private PreparedStatement prepare(String cypher, StatementCatalog catalog) throws SQLException {
		var stmt = this.connection.prepareStatement(cypher);
		for (var name : catalog.getParameterNames()) {
			if (!name.matches("\\d+")) {
				stmt.close();
				throw new IllegalArgumentException("Named parameters are not supported, found $" + name);
			}
			stmt.setObject(Integer.parseInt(name), DUMMY_PARAMETER_VALUE);
		}
		return stmt;
	}

}
