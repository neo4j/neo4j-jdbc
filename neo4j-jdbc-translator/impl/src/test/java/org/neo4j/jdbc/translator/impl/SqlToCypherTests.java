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

import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

import org.jooq.SQLDialect;
import org.jooq.impl.ParserException;
import org.junit.jupiter.api.DynamicContainer;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.neo4j.cypherdsl.core.renderer.Configuration;
import org.neo4j.cypherdsl.core.renderer.Dialect;
import org.neo4j.cypherdsl.core.renderer.Renderer;
import org.neo4j.cypherdsl.parser.CypherParser;
import org.neo4j.jdbc.translator.spi.Translator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

/**
 * @author Michael J. Simons
 * @author Michael Hunger
 */
class SqlToCypherTests {

	private static final Translator NON_PRETTY_PRINTING_TRANSLATOR = SqlToCypher
		.with(SqlToCypherConfig.builder().withPrettyPrint(false).withAlwaysEscapeNames(false).build());

	static Stream<Arguments> concatShouldWork() {
		return Stream.of(Arguments.of("SELECT 'a' || 'b'", "RETURN ('a' + 'b')"),
				Arguments.of("SELECT 'a' || 'b' || 'c'", "RETURN (('a' + 'b') + 'c')"),
				Arguments.of("SELECT CONCAT('a', 'b')", "RETURN ('a' + 'b')"),
				Arguments.of("SELECT CONCAT('a')", "RETURN 'a'"),
				Arguments.of("SELECT CONCAT('a', 'b', 'c')", "RETURN ('a' + ('b' + 'c'))"));
	}

	@ParameterizedTest
	@MethodSource
	void concatShouldWork(String sql, String expectedCypher) {

		var cypher = NON_PRETTY_PRINTING_TRANSLATOR.translate(sql);
		assertThat(cypher).isEqualTo(expectedCypher);
	}

	@Test
	void singleTable() {
		var cypher = NON_PRETTY_PRINTING_TRANSLATOR.translate(
				"""
						SELECT "installed_rank","version","description","type","script","checksum","installed_on","installed_by","execution_time","success"
						FROM "public"."flyway_schema_history"
						WHERE "installed_rank" > ?
						ORDER BY "installed_rank"
						""");
		assertThat(cypher).isEqualTo(
				"MATCH (flyway_schema_history:flyway_schema_history) WHERE flyway_schema_history.installed_rank > $1 RETURN flyway_schema_history.installed_rank AS installed_rank, flyway_schema_history.version AS version, flyway_schema_history.description AS description, flyway_schema_history.type AS type, flyway_schema_history.script AS script, flyway_schema_history.checksum AS checksum, flyway_schema_history.installed_on AS installed_on, flyway_schema_history.installed_by AS installed_by, flyway_schema_history.execution_time AS execution_time, flyway_schema_history.success AS success ORDER BY flyway_schema_history.installed_rank");
	}

	@Test
	void selectNShouldWork() {
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate("SELECT 1")).isEqualTo("RETURN 1");
	}

	@Test
	void parsingExceptionMustBeWrapped() {
		assertThatIllegalArgumentException().isThrownBy(() -> NON_PRETTY_PRINTING_TRANSLATOR.translate("whatever"))
			.withCauseInstanceOf(ParserException.class);
	}

	@Test
	void nonSupportedStatementsShouldBeCaught() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> NON_PRETTY_PRINTING_TRANSLATOR.translate("CREATE SEQUENCE IF NOT EXISTS bike_id"))
			.withMessageStartingWith("Unsupported SQL expression: create sequence if not exists bike_id");

	}

	@Test
	void countStar() {
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate("SELECT count(*) FROM test_write__c"))
			.isEqualTo("MATCH (test_write__c:test_write__c) RETURN count(*)");
	}

	@Test
	void countDistinctStar() {
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate("SELECT count(DISTINCT t.n) FROM test_write__c t"))
			.isEqualTo("MATCH (t:test_write__c) RETURN count(DISTINCT t.n)");
	}

	@Test
	void inClauseWithConstants() {

		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate("""
				SELECT * FROM public.Genre
				WHERE name IN ('action comedy film', 'romcom')
				""")).isEqualTo("MATCH (genre:Genre) WHERE genre.name IN ['action comedy film', 'romcom'] RETURN *");
	}

	@Test
	void inClauseWithConstantsJoin() {

		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate("""
				SELECT * FROM Movie NATURAL JOIN HAS NATURAL JOIN Genre
				WHERE genre.name IN ('action comedy film', 'romcom')
				""")).isEqualTo(
				"MATCH (movie:Movie)-[has:HAS]->(genre:Genre) WHERE genre.name IN ['action comedy film', 'romcom'] RETURN *");
	}

	@Test
	void inClauseWithConstantsJoinWithmeta() throws SQLException {

		DatabaseMetaData databaseMetaData = mock(DatabaseMetaData.class);
		given(databaseMetaData.getTables(any(), any(), any(), any())).willReturn(mock(ResultSet.class));
		var resultSet = TestUtils.makeColumns("title");
		given(databaseMetaData.getColumns(null, null, "Movie", null)).willReturn(resultSet);
		resultSet = TestUtils.makeColumns("foobar");
		given(databaseMetaData.getColumns(null, null, "HAS", null)).willReturn(resultSet);
		resultSet = TestUtils.makeColumns("name");
		given(databaseMetaData.getColumns(null, null, "Genre", null)).willReturn(resultSet);

		var renderer = Renderer.getRenderer(Configuration.newConfig()
			.withPrettyPrint(false)
			.alwaysEscapeNames(false)
			.withDialect(Dialect.NEO4J_5)
			.build());

		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate("""
				SELECT * FROM Movie NATURAL JOIN HAS NATURAL JOIN Genre
				WHERE genre.name IN ('action comedy film', 'romcom')
				""", databaseMetaData)).isEqualTo(renderer.render(CypherParser.parse("""
				MATCH (movie:Movie)-[has:HAS]->(genre:Genre)
				WHERE genre.name IN ['action comedy film', 'romcom']
				RETURN elementId(movie) AS `v$id`, movie.title AS title, elementId(movie) AS `v$movie_id`,
					elementId(has) AS `v$id1`, has.foobar AS foobar,
					elementId(genre) AS `v$genre_id`, elementId(genre) AS `v$id2`, genre.name AS name
				""")));
	}

	@Test
	void plainColumnsEverywhere() throws SQLException {

		DatabaseMetaData databaseMetaData = mock(DatabaseMetaData.class);
		given(databaseMetaData.getTables(any(), any(), any(), any())).willReturn(mock(ResultSet.class));
		var resultSet1 = TestUtils.makeColumns("title", "released");
		var resultSet2 = TestUtils.makeColumns("title", "released");
		var resultSet3 = TestUtils.makeColumns("title", "released");
		var resultSet4 = TestUtils.makeColumns("title", "released");
		given(databaseMetaData.getColumns(null, null, "Movie", null)).willReturn(resultSet1)
			.willReturn(resultSet2)
			.willReturn(resultSet3)
			.willReturn(resultSet4);
		resultSet1 = TestUtils.makeColumns(null);
		resultSet2 = TestUtils.makeColumns(null);
		resultSet3 = TestUtils.makeColumns(null);
		given(databaseMetaData.getColumns(null, null, "HAS", null)).willReturn(resultSet1)
			.willReturn(resultSet2)
			.willReturn(resultSet3);
		resultSet1 = TestUtils.makeColumns("name");
		resultSet2 = TestUtils.makeColumns("name");
		resultSet3 = TestUtils.makeColumns("name");
		given(databaseMetaData.getColumns(null, null, "Genre", null)).willReturn(resultSet1)
			.willReturn(resultSet2)
			.willReturn(resultSet3);

		var sql = "SELECT title, released from Movie NATURAL JOIN HAS NATURAL JOIN Genre where name IN ('action film') order by title";
		var expected = "MATCH (movie:Movie)-[has:HAS]->(genre:Genre) WHERE genre.name IN ['action film'] RETURN movie.title, movie.released ORDER BY movie.title";

		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(sql, databaseMetaData)).isEqualTo(expected);
	}

	@Test
	void projectingRandomColumnsFromTable() {

		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate("SELECT name, born FROM Person"))
			.isEqualTo("MATCH (person:Person) RETURN person.name AS name, person.born AS born");
	}

	@Test
	void projectingRandomColumnsFromTable2() {

		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate("SELECT name, born FROM Person p"))
			.isEqualTo("MATCH (p:Person) RETURN p.name AS name, p.born AS born");
	}

	@Test
	void projectingRandomColumnsFromTable3() {

		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate("SELECT p.name, p.born FROM Person p"))
			.isEqualTo("MATCH (p:Person) RETURN p.name, p.born");
	}

	@Test
	void joinsUsing() {

		var in = """
				SELECT p, m FROM Person p
				JOIN Movie m USING (ACTED_IN)
				""";
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(in))
			.isEqualTo("MATCH (p:Person)-[acted_in:ACTED_IN]->(m:Movie) RETURN p, m");
	}

	@Test
	void naturalJoins() {

		var in = """
				SELECT p, c FROM Person p
				NATURAL JOIN ACTED_IN r
				NATURAL JOIN Movie m
				NATURAL JOIN PLAYED_IN
				NATURAL JOIN Cinema c
				""";
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(in))
			.isEqualTo("MATCH (p:Person)-[r:ACTED_IN]->(m:Movie)-[played_in:PLAYED_IN]->(c:Cinema) RETURN p, c");
	}

	@Test
	void naturalAndUsingJoins() {

		var in = """
				SELECT p, r, m FROM Person p
				NATURAL JOIN ACTED_IN r
				JOIN Movie m USING (MOVIE_ID)
				""";
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(in))
			.isEqualTo("MATCH (p:Person)-[r:ACTED_IN]->(m:Movie) RETURN p, r, m");
	}

	@Test
	void naturalAndOnJoins() {

		var in = """
				SELECT p, r, m FROM Person p
				NATURAL JOIN ACTED_IN r
				JOIN Movie m ON (m.id = r.movie_id)
				""";
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(in))
			.isEqualTo("MATCH (p:Person)-[r:ACTED_IN]->(m:Movie) RETURN p, r, m");
	}

	@Test
	void namedParameterPrefixForParsingShouldBeConfigurable() {
		var translator = SqlToCypher.with(SqlToCypherConfig.builder()
			.withParseNamedParamPrefix("$")
			.withPrettyPrint(false)
			.withAlwaysEscapeNames(true)
			.build());
		assertThat(translator.translate("INSERT INTO Movie (Movie.title) VALUES($a)"))
			.isEqualTo("CREATE (movie:`Movie` {title: $a})");
	}

	@Test
	void standardInsertShouldWork() {
		var translator = SqlToCypher
			.with(SqlToCypherConfig.builder().withPrettyPrint(false).withAlwaysEscapeNames(true).build());
		assertThat(translator.translate("INSERT INTO Movie (Movie.title) VALUES('a')"))
			.isEqualTo("CREATE (movie:`Movie` {title: 'a'})");
	}

	@Test
	void unwindWithMergeWithoutPropertiesIsNotSupported() {
		var sql = """
					INSERT INTO People (first_name, last_name, born) VALUES
					('Helge', 'Schneider', 1955),
					('Bela', 'B', 1962) ON CONFLICT DO NOTHING
				""";
		var translator = SqlToCypher
			.with(SqlToCypherConfig.builder().withPrettyPrint(false).withAlwaysEscapeNames(true).build());
		assertThatExceptionOfType(UnsupportedOperationException.class).isThrownBy(() -> translator.translate(sql))
			.withMessage(
					"`ON DUPLICATE` and `ON CONFLICT` clauses are not supported when inserting multiple rows without using a property to merge on");
	}

	DatabaseMetaData mockRelationshipMeta(List<Rel> rels) throws SQLException {
		var cbvs = mock(ResultSet.class);
		given(cbvs.next()).willReturn(false);

		var databaseMetadata = mock(DatabaseMetaData.class);
		given(databaseMetadata.getTables(null, null, null, new String[] { "CBV" })).willReturn(cbvs);

		var relationships = mock(ResultSet.class);

		for (var rel1 : rels) {
			given(relationships.next()).willReturn(true);
			given(relationships.getString("REMARKS"))
				.willReturn(String.join("\n", rel1.source(), rel1.rel(), rel1.target()));
			given(relationships.getString("TYPE")).willReturn("RELATIONSHIP");
			given(databaseMetadata.getTables(null, null, String.join("_", rel1.source(), rel1.rel(), rel1.target()),
					new String[] { "TABLE", "RELATIONSHIP" }))
				.willReturn(relationships);
		}
		given(relationships.next()).willReturn(false);
		given(databaseMetadata.getColumns(any(), any(), any(), any())).willReturn(mock(ResultSet.class));
		return databaseMetadata;
	}

	@Test
	void insertIntoRelationshipsWithMergeIsNotoSupported() throws SQLException {
		var sql = "	INSERT INTO Person_ACTED_IN_Movie (a, b, c) VALUES('a', 'b', 'c') ON CONFLICT DO NOTHING\n";

		var databaseMetadata = mockRelationshipMeta(List.of(new Rel("Person", "ACTED_IN", "Movie")));

		var translator = SqlToCypher
			.with(SqlToCypherConfig.builder().withPrettyPrint(false).withAlwaysEscapeNames(true).build());
		assertThatExceptionOfType(UnsupportedOperationException.class)
			.isThrownBy(() -> translator.translate(sql, databaseMetadata))
			.withMessage("`ON DUPLICATE` and `ON CONFLICT` clauses are not supported for inserting relationships");
	}

	@ParameterizedTest
	@CsvSource(delimiterString = "|",
			textBlock = """
					true  | INSERT INTO A_RELATED_TO_B (a.id, b.id) VALUES (?, ?)                                                                                                   | MERGE (_start:A {id: $1}) MERGE (_end:B {id: $2}) CREATE (_start)-[:RELATED_TO]->(_end)
					true  | INSERT INTO A_RELATED_TO_B (id, b.id) VALUES (?, ?)                                                                                                     | MERGE (_start:A {id: $1}) MERGE (_end:B {id: $2}) CREATE (_start)-[:RELATED_TO]->(_end)
					true  | INSERT INTO A_RELATED_TO_B (a.id, id) VALUES (?, ?)                                                                                                     | MERGE (_start:A {id: $1}) MERGE (_end:B {id: $2}) CREATE (_start)-[:RELATED_TO]->(_end)
					true  | INSERT INTO A_RELATED_TO_B (id, id) VALUES (?, ?)                                                                                                       | MERGE (_start:A {id: $2}) CREATE (_end:B) CREATE (_start)-[:RELATED_TO]->(_end)
					true  | INSERT INTO A_RELATED_TO_B (a, b, c) VALUES (?, ?, ?)                                                                                                   | CREATE (_start:A) CREATE (_end:B) CREATE (_start)-[:RELATED_TO {a: $1, b: $2, c: $3}]->(_end)
					true  | INSERT INTO User_LIKES_Music (name, genre) VALUES(?,?)                                                                                                  | MERGE (_start:User {name: $1}) MERGE (_end:Music {genre: $2}) CREATE (_start)-[:LIKES]->(_end)
					true  | INSERT INTO User_LIKES_Music (v$user_id, v$music_id) VALUES(?,?)                                                                                        | MATCH (_start:User WHERE elementId(_start) = $1) MATCH (_end:Music WHERE elementId(_end) = $2) CREATE (_start)-[:LIKES]->(_end)
					true  | INSERT INTO User_LIKES_Music (v$user_id, v$music_id) VALUES('x','y'),('a','b')                                                                          | UNWIND [{start: {_elementId: 'x'}, rel: {}, end: {_elementId: 'y'}}, {start: {_elementId: 'a'}, rel: {}, end: {_elementId: 'b'}}] AS properties MATCH (_start:User WHERE elementId(_start) = properties['start']['_elementId']) MATCH (_end:Music WHERE elementId(_end) = properties['end']['_elementId']) CREATE (_start)-[user_likes_music:LIKES]->(_end) SET user_likes_music = properties['rel']
					true  | INSERT INTO Person_ACTED_IN_Movie (a, b, c, Person_ACTED_IN_Movie.d, Person_ACTED_IN_Movie.e) VALUES('a', 'b', 'c', 'd', 'e')                           | MERGE (_start:Person {a: 'a'}) MERGE (_end:Movie {c: 'c'}) CREATE (_start)-[:ACTED_IN {b: 'b', d: 'd', e: 'e'}]->(_end)
					true  | INSERT INTO Person_ACTED_IN_Movie (b, c, Person_ACTED_IN_Movie.d, Person_ACTED_IN_Movie.e) VALUES('b', 'c', 'd', 'e')                                   | CREATE (_start:Person) MERGE (_end:Movie {c: 'c'}) CREATE (_start)-[:ACTED_IN {b: 'b', d: 'd', e: 'e'}]->(_end)
					true  | INSERT INTO Person_ACTED_IN_Movie (a, b, Person_ACTED_IN_Movie.d, Person_ACTED_IN_Movie.e) VALUES('a', 'b', 'd', 'e')                                   | MERGE (_start:Person {a: 'a'}) CREATE (_end:Movie) CREATE (_start)-[:ACTED_IN {b: 'b', d: 'd', e: 'e'}]->(_end)
					true  | INSERT INTO Person_ACTED_IN_Movie (a, b, c, d) VALUES ('av1', 'bv1', 'cv1', 'dv1'), ('av2', 'bv2', 'cv2', 'dv2')                                        | UNWIND [{start: {a: 'av1'}, rel: {b: 'bv1', d: 'dv1'}, end: {c: 'cv1'}}, {start: {a: 'av2'}, rel: {b: 'bv2', d: 'dv2'}, end: {c: 'cv2'}}] AS properties MERGE (_start:Person {a: properties['start']['a']}) MERGE (_end:Movie {c: properties['end']['c']}) CREATE (_start)-[person_acted_in_movie:ACTED_IN]->(_end) SET person_acted_in_movie = properties['rel']
					true  | INSERT INTO Person_ACTED_IN_Movie (b, c, d) VALUES ('bv1', 'cv1', 'dv1'), ('bv2', 'cv2', 'dv2')                                                         | UNWIND [{start: {}, rel: {b: 'bv1', d: 'dv1'}, end: {c: 'cv1'}}, {start: {}, rel: {b: 'bv2', d: 'dv2'}, end: {c: 'cv2'}}] AS properties CREATE (_start:Person) MERGE (_end:Movie {c: properties['end']['c']}) CREATE (_start)-[person_acted_in_movie:ACTED_IN]->(_end) SET person_acted_in_movie = properties['rel']
					true  | INSERT INTO Person_ACTED_IN_Movie (a, b, d) VALUES ('av1', 'bv1', 'dv1'), ('av2', 'bv2', 'dv2')                                                         | UNWIND [{start: {a: 'av1'}, rel: {b: 'bv1', d: 'dv1'}, end: {}}, {start: {a: 'av2'}, rel: {b: 'bv2', d: 'dv2'}, end: {}}] AS properties MERGE (_start:Person {a: properties['start']['a']}) CREATE (_end:Movie) CREATE (_start)-[person_acted_in_movie:ACTED_IN]->(_end) SET person_acted_in_movie = properties['rel']
					false | INSERT INTO Person_ACTED_IN_Movie (a, b, c, ACTED_IN.d, ACTED_IN.e) VALUES('a', 'b', 'c', 'd', 'e')                                                     | CREATE (_start:Person) CREATE (_end:Movie) CREATE (_start)-[:ACTED_IN {d: 'd', e: 'e', a: 'a', b: 'b', c: 'c'}]->(_end)
					false | INSERT INTO Person_ACTED_IN_Movie (a, b, c, d, ACTED_IN.e) VALUES ('av1', 'bv1', 'cv1', 'dv1', 'ev1'), ('av2', 'bv2', 'cv2', 'dv2', 'ev2')              | UNWIND [{start: {}, rel: {e: 'ev1', a: 'av1', b: 'bv1', c: 'cv1', d: 'dv1'}, end: {}}, {start: {}, rel: {e: 'ev2', a: 'av2', b: 'bv2', c: 'cv2', d: 'dv2'}, end: {}}] AS properties CREATE (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) SET _start = properties['start'] SET person_acted_in_movie = properties['rel'] SET _end = properties['end']
					false | INSERT INTO Person_ACTED_IN_Movie (Person.a, Movie.b, c, d, ACTED_IN.e) VALUES ('av1', 'bv1', 'cv1', 'dv1', 'ev1'), ('av2', 'bv2', 'cv2', 'dv2', 'ev2') | UNWIND [{start: {a: 'av1'}, rel: {e: 'ev1', c: 'cv1', d: 'dv1'}, end: {b: 'bv1'}}, {start: {a: 'av2'}, rel: {e: 'ev2', c: 'cv2', d: 'dv2'}, end: {b: 'bv2'}}] AS properties MERGE (_start:Person {a: properties['start']['a']}) MERGE (_end:Movie {b: properties['end']['b']}) CREATE (_start)-[person_acted_in_movie:ACTED_IN]->(_end) SET person_acted_in_movie = properties['rel']
					""")
	void insertIntoRelationshipTableShouldWork(boolean withMeta, String sql, String cypher) throws SQLException {
		var translator = SqlToCypher
			.with(SqlToCypherConfig.builder().withPrettyPrint(false).withAlwaysEscapeNames(false).build());

		DatabaseMetaData databaseMetadata = null;
		if (withMeta) {
			databaseMetadata = mockRelationshipMeta(List.of(new Rel("Person", "ACTED_IN", "Movie"),
					new Rel("User", "LIKES", "Music"), new Rel("A", "RELATED_TO", "B")));
			mockColumnResults(databaseMetadata, "Person", "a");
			mockColumnResults(databaseMetadata, "Person_ACTED_IN_Movie", "b", "d");
			mockColumnResults(databaseMetadata, "Movie", "c");

			mockColumnResults(databaseMetadata, "User", "name");
			mockColumnResults(databaseMetadata, "User_LIKES_Music", "v$user_id", "v$music_id");
			mockColumnResults(databaseMetadata, "Music", "genre");

			mockColumnResults(databaseMetadata, "A", "id");
			mockColumnResults(databaseMetadata, "A_RELATED_TO_B", "v$a_id", "v$b_id");
			mockColumnResults(databaseMetadata, "B", "id");
		}

		assertThat(translator.translate(sql, databaseMetadata)).isEqualTo(cypher);

		if (withMeta) {
			verify(databaseMetadata).getTables(null, null, null, new String[] { "CBV" });
			if (sql.contains("Person_ACTED_IN_Movie")) {
				verify(databaseMetadata).getTables(null, null, "Person_ACTED_IN_Movie",
						new String[] { "TABLE", "RELATIONSHIP" });
			}
			else if (sql.contains("User_LIKES_Music")) {
				verify(databaseMetadata).getTables(null, null, "User_LIKES_Music",
						new String[] { "TABLE", "RELATIONSHIP" });
			}
			else {
				verify(databaseMetadata).getTables(null, null, "A_RELATED_TO_B",
						new String[] { "TABLE", "RELATIONSHIP" });
			}
			verify(databaseMetadata, times(3)).getColumns(any(), any(), anyString(), any());
			verifyNoMoreInteractions(databaseMetadata);
		}
	}

	@ParameterizedTest
	@CsvSource(delimiterString = "|",
			textBlock = """
					true  | UPDATE Person_ACTED_IN_Movie SET b = 'x' WHERE a = 'y' AND c = 'z'                       | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE (_start.a = 'y' AND _end.c = 'z') SET person_acted_in_movie.b = 'x'
					true  | UPDATE Person_ACTED_IN_Movie SET b = 'x' WHERE v$id = 'y'                                | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE elementId(person_acted_in_movie) = 'y' SET person_acted_in_movie.b = 'x'
					true  | UPDATE Person_ACTED_IN_Movie SET b = 'x'                                                 | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) SET person_acted_in_movie.b = 'x'
					true  | UPDATE Person_ACTED_IN_Movie SET a = 'x'                                                 | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) SET _start.a = 'x'
					true  | UPDATE Person_ACTED_IN_Movie SET c = 'x'                                                 | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) SET _end.c = 'x'
					true  | UPDATE Person_ACTED_IN_Movie SET a = 'x' WHERE v$movie_id = 'wurstsalat'                 | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE elementId(_end) = 'wurstsalat' SET _start.a = 'x'
					false | UPDATE Person_ACTED_IN_Movie SET b = 'x' WHERE a = 'y' AND c = 'z'                       | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE (person_acted_in_movie.a = 'y' AND person_acted_in_movie.c = 'z') SET person_acted_in_movie.b = 'x'
					false | UPDATE Person_ACTED_IN_Movie SET b = 'x' WHERE v$id = 'y'                                | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE elementId(person_acted_in_movie) = 'y' SET person_acted_in_movie.b = 'x'
					false | UPDATE Person_ACTED_IN_Movie SET b = 'x'                                                 | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) SET person_acted_in_movie.b = 'x'
					false | UPDATE Person_ACTED_IN_Movie SET a = 'x'                                                 | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) SET person_acted_in_movie.a = 'x'
					false | UPDATE Person_ACTED_IN_Movie SET c = 'x'                                                 | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) SET person_acted_in_movie.c = 'x'
					false | UPDATE Person_ACTED_IN_Movie SET a = 'x' WHERE v$movie_id = 'wurstsalat'                 | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE elementId(_end) = 'wurstsalat' SET person_acted_in_movie.a = 'x'
					false | UPDATE Person_ACTED_IN_Movie SET ACTED_IN.b = 'x' WHERE Person.a = 'y' AND Movie.c = 'z' | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE (_start.a = 'y' AND _end.c = 'z') SET person_acted_in_movie.b = 'x'
					false | UPDATE Person_ACTED_IN_Movie SET ACTED_IN.b = 'x' WHERE v$id = 'y'                       | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE elementId(person_acted_in_movie) = 'y' SET person_acted_in_movie.b = 'x'
					false | UPDATE Person_ACTED_IN_Movie SET ACTED_IN.b = 'x'                                        | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) SET person_acted_in_movie.b = 'x'
					false | UPDATE Person_ACTED_IN_Movie SET Person.a = 'x'                                          | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) SET _start.a = 'x'
					false | UPDATE Person_ACTED_IN_Movie SET Movie.c = 'x'                                           | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) SET _end.c = 'x'
					false | UPDATE Person_ACTED_IN_Movie SET Person.a = 'x' WHERE v$movie_id = 'wurstsalat'          | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE elementId(_end) = 'wurstsalat' SET _start.a = 'x'
					""")
	void updateRelationshipTableShouldWork(boolean withMeta, String sql, String cypher) throws SQLException {
		var translator = SqlToCypher
			.with(SqlToCypherConfig.builder().withPrettyPrint(false).withAlwaysEscapeNames(false).build());

		DatabaseMetaData databaseMetadata = null;
		if (withMeta) {
			databaseMetadata = mockRelationshipMeta(List.of(new Rel("Person", "ACTED_IN", "Movie")));

			mockColumnResults(databaseMetadata, "Person", "a");
			mockColumnResults(databaseMetadata, "Person_ACTED_IN_Movie", "b", "d");
			mockColumnResults(databaseMetadata, "Movie", "c");
		}

		assertThat(translator.translate(sql, databaseMetadata)).isEqualTo(cypher);
	}

	@ParameterizedTest
	@CsvSource(delimiterString = "|",
			textBlock = """
					true  | DELETE FROM Person_ACTED_IN_Movie WHERE v$id = 'asd'                     | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE elementId(person_acted_in_movie) = 'asd' DELETE person_acted_in_movie
					true  | DELETE FROM Person_ACTED_IN_Movie WHERE v$person_id = 'asd'              | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE elementId(_start) = 'asd' DELETE person_acted_in_movie
					true  | DELETE FROM Person_ACTED_IN_Movie WHERE v$movie_id = 'asd'               | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE elementId(_end) = 'asd' DELETE person_acted_in_movie
					true  | DELETE FROM Person_ACTED_IN_Movie                                        | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) DELETE person_acted_in_movie
					true  | DELETE FROM Person_ACTED_IN_Movie WHERE a = 'x'                          | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE _start.a = 'x' DELETE person_acted_in_movie
					true  | DELETE FROM Person_ACTED_IN_Movie WHERE Person.a = 'x'                   | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE _start.a = 'x' DELETE person_acted_in_movie
					true  | DELETE FROM Person_ACTED_IN_Movie WHERE b = 'x'                          | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE person_acted_in_movie.b = 'x' DELETE person_acted_in_movie
					true  | DELETE FROM Person_ACTED_IN_Movie WHERE ACTED_IN.b = 'x'                 | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE person_acted_in_movie.b = 'x' DELETE person_acted_in_movie
					true  | DELETE FROM Person_ACTED_IN_Movie WHERE c = 'x'                          | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE _end.c = 'x' DELETE person_acted_in_movie
					true  | DELETE FROM Person_ACTED_IN_Movie WHERE Movie.c = 'x'                    | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE _end.c = 'x' DELETE person_acted_in_movie
					true  | TRUNCATE TABLE Person_ACTED_IN_Movie                                     | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) DELETE person_acted_in_movie
					true  | DELETE FROM Person_ACTED_IN_Movie WHERE a = 'x' AND b = 'x' AND c = 'x'  | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE (_start.a = 'x' AND person_acted_in_movie.b = 'x' AND _end.c = 'x') DELETE person_acted_in_movie
					false | DELETE FROM Person_ACTED_IN_Movie                                        | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) DELETE person_acted_in_movie
					false | DELETE FROM Person_ACTED_IN_Movie WHERE a = 'x'                          | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE person_acted_in_movie.a = 'x' DELETE person_acted_in_movie
					false | DELETE FROM Person_ACTED_IN_Movie WHERE Person.a = 'x'                   | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE _start.a = 'x' DELETE person_acted_in_movie
					false | DELETE FROM Person_ACTED_IN_Movie WHERE b = 'x'                          | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE person_acted_in_movie.b = 'x' DELETE person_acted_in_movie
					false | DELETE FROM Person_ACTED_IN_Movie WHERE ACTED_IN.b = 'x'                 | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE person_acted_in_movie.b = 'x' DELETE person_acted_in_movie
					false | DELETE FROM Person_ACTED_IN_Movie WHERE c = 'x'                          | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE person_acted_in_movie.c = 'x' DELETE person_acted_in_movie
					false | DELETE FROM Person_ACTED_IN_Movie WHERE Movie.c = 'x'                    | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE _end.c = 'x' DELETE person_acted_in_movie
					false | TRUNCATE TABLE Person_ACTED_IN_Movie                                     | MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) DELETE person_acted_in_movie
					""")
	void deleteFromRelationshipTableShouldWork(boolean withMeta, String sql, String cypher) throws SQLException {
		var translator = SqlToCypher
			.with(SqlToCypherConfig.builder().withPrettyPrint(false).withAlwaysEscapeNames(false).build());

		DatabaseMetaData databaseMetadata = null;
		if (withMeta) {
			databaseMetadata = mockRelationshipMeta(List.of(new Rel("Person", "ACTED_IN", "Movie")));

			mockColumnResults(databaseMetadata, "Person", "a");
			mockColumnResults(databaseMetadata, "Person_ACTED_IN_Movie", "b", "d");
			mockColumnResults(databaseMetadata, "Movie", "c");
		}

		assertThat(translator.translate(sql, databaseMetadata)).isEqualTo(cypher);
	}

	private void mockColumnResults(DatabaseMetaData databaseMetadata, String targetTable, String columnName,
			String... more) throws SQLException {

		var lhsColumns = mock(ResultSet.class);
		Boolean[] next = new Boolean[more.length + 1];
		for (int i = 0; i < more.length; ++i) {
			next[i] = true;
		}

		for (int i = 0; i < next.length; ++i) {
			given(lhsColumns.getString("IS_GENERATEDCOLUMN"))
				.willReturn(((i != 0) ? more[i - 1] : columnName).startsWith("v$") ? "YES" : "NO");
		}

		next[more.length] = false;
		given(lhsColumns.getString("COLUMN_NAME")).willReturn(columnName, more);
		given(lhsColumns.next()).willReturn(true, next);
		given(databaseMetadata.getColumns(null, null, targetTable, null)).willReturn(lhsColumns);
	}

	@Test
	void simpleUpdateShouldWork() {

		var translator = SqlToCypher.defaultTranslator();
		assertThat(translator.translate("UPDATE Actor a SET name = 'Foo' WHERE id(a) = 4711"))
			.isEqualTo("MATCH (a:Actor) WHERE id(a) = 4711 SET a.name = 'Foo'");
	}

	@Test
	void emptyStatementShouldNotFail() {

		var cypher = SqlToCypher.defaultTranslator().translate("   // test");
		assertThat(cypher).isEqualTo("FINISH");
	}

	@Test
	void outerSelectStarShouldBeRemoved() {

		var translator = SqlToCypher.defaultTranslator();
		assertThat(translator
			.translate("SELECT * FROM (SELECT * FROM \"Movie\") AS \"tempTable_5301953691072342668\" WHERE 1 = 0"))
			.isEqualTo("MATCH (movie:Movie) RETURN * LIMIT 1");
	}

	@Test
	void upsert() {

		assertThat(
				NON_PRETTY_PRINTING_TRANSLATOR.translate("INSERT INTO Movie(title) VALUES(?) ON DUPLICATE KEY IGNORE"))
			.isEqualTo("MERGE (movie:Movie {title: $1})");
	}

	@Test // GH-675
	void simpleDistinct() {

		assertThat(NON_PRETTY_PRINTING_TRANSLATOR
			.translate("select distinct \"NAME\" from \"Pgm\" where \"snapshotId\" = ?"))
			.isEqualTo("MATCH (pgm:Pgm) WHERE pgm.snapshotId = $1 RETURN DISTINCT pgm.NAME AS NAME");
	}

	@ParameterizedTest
	@CsvSource(delimiterString = "|", textBlock = """
			SELECT id(n) FROM Movies n|MATCH (n:`Movies`) RETURN id(n)
			SELECT elementId(n) FROM Movies n|MATCH (n:`Movies`) RETURN elementId(n)
			SELECT foobar('const', bazbar(:a))|RETURN foobar('const', bazbar($a))
			""")
	void parserShallNotFailOnUnknownFunctions(String in, String expected) {

		var translator = SqlToCypher
			.with(SqlToCypherConfig.builder().withPrettyPrint(false).withAlwaysEscapeNames(true).build());
		assertThat(translator.translate(in)).isEqualTo(expected);
	}

	@ParameterizedTest
	@CsvSource(delimiterString = "|",
			textBlock = """
					SELECT name FROM Movie GROUP BY name                  | MATCH (movie:Movie) RETURN movie.name AS name
					SELECT name AS x FROM Movie GROUP BY x                | MATCH (movie:Movie) RETURN movie.name AS x
					SELECT v$id FROM Movie GROUP BY title                 | MATCH (movie:Movie) WITH elementId(movie) AS `v$id`, movie.title AS __group_col_0 RETURN `v$id`
					SELECT v$id, count(*) FROM Movie GROUP BY v$id        | MATCH (movie:Movie) RETURN elementId(movie) AS `v$id`, count(*)
					SELECT v$id, count(*) FROM Movie GROUP BY v$id, title | MATCH (movie:Movie) WITH elementId(movie) AS `v$id`, count(*) AS `count(*)`, movie.title AS __group_col_0 RETURN `v$id`, `count(*)`
					SELECT * FROM Movie GROUP BY title                    | MATCH (movie:Movie) WITH *, movie.title AS __group_col_0 RETURN *
					SELECT Movie.name AS x FROM Movie GROUP BY x          | MATCH (movie:Movie) RETURN movie.name AS x
					SELECT `Person`.`name` AS `name`, `Person_DIRECTED_Movie`.`v$movie_id` AS `v_movie_id` FROM `public`.`Person` `Person` INNER JOIN `public`.`Person_DIRECTED_Movie` `Person_DIRECTED_Movie` ON (`Person`.`v$id` = `Person_DIRECTED_Movie`.`v$id`) GROUP BY `name`, `v_movie_id` | MATCH (person:Person)-[person_directed_movie:DIRECTED WHERE elementId(person) = elementId(person_directed_movie)]->(_end:Movie) RETURN person.name AS name, elementId(_end) AS v_movie_id
					SELECT Person.name AS name, Person_DIRECTED_Movie.v$movie_id AS v_movie_id FROM Person Person INNER JOIN Person_DIRECTED_Movie Person_DIRECTED_Movie ON (Person.v$id = Person_DIRECTED_Movie.v$id) GROUP BY name, v_movie_id | MATCH (person:Person)-[person_directed_movie:DIRECTED WHERE elementId(person) = elementId(person_directed_movie)]->(_end:Movie) RETURN person.name AS name, elementId(_end) AS v_movie_id
					SELECT Movie.title AS title, Person_DIRECTED_Movie.v$movie_id AS v_movie_id FROM public.Movie Movie INNER JOIN public.Person_DIRECTED_Movie Person_DIRECTED_Movie ON (Movie.v$id = Person_DIRECTED_Movie.v$id) INNER JOIN Person ON (Person.v$id = Person_DIRECTED_Movie.v$person_in) GROUP BY Person.name, v_movie_id | MATCH (person:Person)-[person_directed_movie:DIRECTED WHERE elementId(person) = elementId(person_directed_movie)]->(movie:Movie) WITH movie.title AS title, elementId(movie) AS v_movie_id, person.name AS __group_col_0 RETURN title, v_movie_id
					""")
	void groupByWithoutAggregate(String sql, String cypher) {

		var translator = SqlToCypher
			.with(SqlToCypherConfig.builder().withPrettyPrint(false).withAlwaysEscapeNames(false).build());
		assertThat(translator.translate(sql)).isEqualTo(cypher);
	}

	@ParameterizedTest
	@CsvSource(textBlock = """
			,,MATCH (movies:movies)$RETURN *
			true,,MATCH (movies:movies)$RETURN *
			false,,MATCH (movies:movies) RETURN *
			,true,MATCH (movies:`movies`)$RETURN *
			,false,MATCH (movies:movies)$RETURN *
			true,false,MATCH (movies:movies)$RETURN *
			true,true,MATCH (movies:`movies`)$RETURN *
			false,false,MATCH (movies:movies)$RETURN *
			false,true,MATCH (movies:`movies`)$RETURN *
			""")
	void escapingShouldWork(Boolean prettyPrint, Boolean alwaysEscapeNames, String expected) {
		var properties = new HashMap<String, Object>();
		if (prettyPrint != null) {
			properties.put("s2c.prettyPrint", prettyPrint.toString());
		}
		if (alwaysEscapeNames != null) {
			properties.put("s2c.alwaysEscapeNames", alwaysEscapeNames.toString());
		}
		var cfg = SqlToCypherConfig.of(properties);
		var defaultCfg = SqlToCypherConfig.defaultConfig();
		assertThat(cfg.isPrettyPrint()).isEqualTo((prettyPrint != null) ? prettyPrint : defaultCfg.isPrettyPrint());
		assertThat(cfg.isAlwaysEscapeNames())
			.isEqualTo((alwaysEscapeNames != null) ? alwaysEscapeNames : defaultCfg.isAlwaysEscapeNames());
		var sql = "Select * from movies";
		var cypher = SqlToCypher.with(cfg).translate(sql);
		assertThat(cypher).isEqualTo(expected.replace("$", cfg.isPrettyPrint() ? System.lineSeparator() : " "));
	}

	@Test
	void orderByColumnsInRelationshipSelects() {
		var translator = SqlToCypher.defaultTranslator();
		var sql = """
				SELECT person_name, role, movie_title
				FROM Person_ACTED_IN_Movie
				WHERE person_name LIKE '%arrie-Anne%'
				ORDER BY person_name, role""";
		assertThat(translator.translate(sql)).isEqualTo(
				"MATCH (_start:Person)-[person_acted_in_movie:ACTED_IN]->(_end:Movie) WHERE _start.name CONTAINS 'arrie-Anne' RETURN _start.name AS person_name, person_acted_in_movie.role AS role, _end.title AS movie_title ORDER BY _start.name, person_acted_in_movie.role");
	}

	@Test
	void extractionShouldFailOnSomeProperties() {
		var translator = SqlToCypher.defaultTranslator();
		assertThatIllegalStateException().isThrownBy(() -> translator.translate("""
				SELECT COUNT(*)
							FROM Orders o
							WHERE CENTURY(OrderDate) = 1997
				""")).withMessage("Unsupported value for date/time extraction: CENTURY");
	}

	@Test
	void parametersInCastsShouldBeTranslatedOnce() {
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate("SELECT cast(? AS date), cast(? AS varchar), ?"))
			.isEqualTo("RETURN date($1), toString($2), $3");
	}

	@Test
	void subqueriesMustNotShadowOuterTables() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> NON_PRETTY_PRINTING_TRANSLATOR
				.translate("SELECT * FROM Person p WHERE EXISTS (SELECT 1 FROM Movie p WHERE p.released > 2000)"))
			.withMessageContaining("shadows a table of the outer query");
	}

	@ParameterizedTest
	@CsvSource(delimiterString = "|",
			textBlock = """
					SELECT DATEADD(day, ?, ?)                                                       | RETURN ($2 + duration({days: $1}))
					SELECT DATE_ADD(?, INTERVAL ? DAY)                                              | RETURN ($1 + duration({days: $2}))
					SELECT TIMESTAMPDIFF(?, ?)                                                      | RETURN duration.inSeconds($2, $1)
					SELECT (SELECT count(?) FROM Movie m WHERE m.title = ?)                         | RETURN COUNT { (m:Movie) WHERE (m.title = $2 AND $1 IS NOT NULL) }
					SELECT ?, (SELECT count(*) FROM Movie m WHERE m.title = ?), ? FROM Person p     | MATCH (p:Person) RETURN $1, COUNT { (m:Movie) WHERE m.title = $2 }, $3
					""")
	void indexedParametersShouldKeepTheirPositions(String sql, String expected) {
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(sql)).isEqualTo(expected);
	}

	static Stream<SQLDialect> indexedParametersShouldKeepTheirPositionsInAllDialects() {
		return Stream.concat(Stream.of(SQLDialect.DEFAULT), SQLDialect.supportedBy(SQLDialect.values()).stream())
			.distinct();
	}

	@ParameterizedTest
	@MethodSource
	void indexedParametersShouldKeepTheirPositionsInAllDialects(SQLDialect dialect) {
		var translator = SqlToCypher
			.with(SqlToCypherConfig.builder().withPrettyPrint(false).withSqlDialect(dialect).build());
		assertThat(translator.translate(
				"SELECT /* ? /* ? */ ? */ DATEADD(day, ?, ?) AS d -- ?\n, '?' AS q, E'it\\'s ?' AS e, \"?\" AS x // ?\n, ? AS y FROM t"))
			.isEqualTo(
					"MATCH (t:t) RETURN ($2 + duration({days: $1})) AS d, '?' AS q, 'it\\'s ?' AS e, t.`?` AS x, $3 AS y");
	}

	@ParameterizedTest
	@CsvSource(delimiterString = "|", quoteCharacter = '~',
			textBlock = """
					DEFAULT | SELECT DATEADD(day, ?, ?) AS [d?]                   | RETURN ($2 + duration({days: $1})) AS `d?`
					DEFAULT | SELECT ? AS [a?]                                    | RETURN $1 AS `a?`
					DEFAULT | SELECT DATEADD(day, ?, ?::date) AS d, t.x::int AS x FROM t | MATCH (t:t) RETURN (date($2) + duration({days: $1})) AS d, toInteger(t.x) AS x
					MYSQL   | ~SELECT DATEADD(day, ?, ?) AS d # ?
					, ? AS e~                                                     | RETURN ($2 + duration({days: $1})) AS d, $3 AS e
					MARIADB | ~SELECT DATEADD(day, ?, ?) AS d # ?
					, ? AS e~                                                     | RETURN ($2 + duration({days: $1})) AS d, $3 AS e
					""")
	void placeholdersShouldBeNumberedByTheParser(SQLDialect dialect, String sql, String expected) {
		var translator = SqlToCypher
			.with(SqlToCypherConfig.builder().withPrettyPrint(false).withSqlDialect(dialect).build());
		assertThat(translator.translate(sql)).isEqualTo(expected);
	}

	@ParameterizedTest
	@CsvSource(delimiterString = "|", textBlock = """
			:  | SELECT :a AS x, ? AS y
			:  | SELECT ? AS y, :a AS x
			:  | SELECT :1 AS x, ? AS y, ? AS z
			:  | SELECT DATEADD(day, ?, ?) AS d, :a AS x
			$  | SELECT $a AS x, ? AS y
			$  | SELECT $1 AS x, ? AS y, ? AS z
			$  | INSERT INTO Movie (a, b, c, d) VALUES($1, $2, ?, ?)
			@  | SELECT @a AS x, ? AS y
			@  | SELECT ? AS y, @a AS x
			""")
	void namedParametersAndIndexedPlaceholdersMustNotBeMixed(String prefix, String sql) {
		var translator = SqlToCypher
			.with(SqlToCypherConfig.builder().withPrettyPrint(false).withParseNamedParamPrefix(prefix).build());
		assertThatIllegalArgumentException().isThrownBy(() -> translator.translate(sql))
			.withMessageContaining("mixes named parameters and indexed placeholders");
	}

	@ParameterizedTest
	@CsvSource(delimiterString = "|", quoteCharacter = '~', textBlock = """
			:  | SELECT :a AS x, '?' AS y           | RETURN $a AS x, '?' AS y
			:  | SELECT :b AS x, :a AS y            | RETURN $b AS x, $a AS y
			$  | SELECT $2 AS x, $1 AS y -- ?       | RETURN $2 AS x, $1 AS y
			@  | SELECT @a AS x, '?' AS y           | RETURN $a AS x, '?' AS y
			""")
	void questionMarksBesideNamedParametersShouldBeFine(String prefix, String sql, String expected) {
		var translator = SqlToCypher
			.with(SqlToCypherConfig.builder().withPrettyPrint(false).withParseNamedParamPrefix(prefix).build());
		assertThat(translator.translate(sql)).isEqualTo(expected);
	}

	@Test
	void placeholdersInQueriesThatCannotBeRenderedShouldBeRejectedWhenUnsure() {
		// jOOQ cannot render DATEADD with quarters in its default dialect, so it cannot
		// tell
		// whether the colon starts a named parameter
		assertThatIllegalArgumentException()
			.isThrownBy(() -> NON_PRETTY_PRINTING_TRANSLATOR.translate("SELECT DATEADD(quarter, ?, ?) AS d, :a AS x"))
			.withMessageContaining("cannot be determined reliably");
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate("SELECT DATEADD(quarter, ?, ?) AS d"))
			.isEqualTo("RETURN ($2 + duration({months: ($1 * 3)})) AS d");
	}

	@Test
	void questionMarksInLiteralsShouldNotBePlaceholders() {
		var literal = "?".repeat(17);
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR
			.translate("SELECT DATEADD(day, ?, ?) AS d, '%s' AS q".formatted(literal)))
			.isEqualTo("RETURN ($2 + duration({days: $1})) AS d, '%s' AS q".formatted(literal));
	}

	@Test
	void placeholdersWithUnknownPositionsShouldBeRejected() {
		// jOOQ drops the value of the duplicate column, and not every question mark is a
		// placeholder
		assertThatIllegalArgumentException()
			.isThrownBy(() -> NON_PRETTY_PRINTING_TRANSLATOR
				.translate("INSERT INTO A_RELATED_TO_B (id, id, x) VALUES (?, ?, '?')"))
			.withMessageContaining("cannot be determined reliably");
	}

	@ParameterizedTest
	@CsvSource(delimiterString = "|",
			textBlock = """
					count(*) FILTER (WHERE m.released > 2000)              | COUNT { (m:Movie) WHERE (m.director = p.name AND m.released > 2000) }
					count(m.tagline) FILTER (WHERE m.released > 2000)      | COUNT { (m:Movie) WHERE (m.director = p.name AND m.released > 2000 AND m.tagline IS NOT NULL) }
					""")
	void filteredCountsShouldOnlyCountMatchingRows(String count, String expected) {
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR
			.translate("SELECT (SELECT " + count + " FROM Movie m WHERE m.director = p.name) AS c FROM Person p"))
			.isEqualTo("MATCH (p:Person) RETURN " + expected + " AS c");
	}

	@Test
	void epochShouldBeComputedFromTheDurationSinceTheEpoch() {
		// Neo4j has epochSeconds only on zoned datetimes, this works for local datetimes
		// and dates, too, and includes fractions of a second
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate("SELECT EXTRACT(EPOCH FROM e.ts) AS s FROM Events e"))
			.isEqualTo(
					"MATCH (e:Events) RETURN (duration.inSeconds(datetime('1970-01-01T00:00:00Z'), e.ts).seconds + (duration.inSeconds(datetime('1970-01-01T00:00:00Z'), e.ts).nanosecondsOfSecond / 1.0E9)) AS s");
	}

	@Test
	void tablesOfEnclosingQueriesShouldNotResolveToRelationshipsOfSubqueries() {
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(
				"SELECT Movie.title FROM Movie WHERE EXISTS (SELECT 1 FROM Person p JOIN Movie m ON m.id = p.directed WHERE m.released > Movie.released)"))
			.isEqualTo(
					"MATCH (movie:Movie) WHERE EXISTS { (p:Person)-[directed:DIRECTED]->(m:Movie) WHERE m.released > movie.released } RETURN movie.title");
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(
				"SELECT Movie.title FROM Movie WHERE EXISTS (SELECT 1 FROM Genre g WHERE g.name = Movie.genre AND EXISTS (SELECT 1 FROM Person p JOIN Movie m ON m.id = p.directed WHERE m.released > Movie.released))"))
			.isEqualTo(
					"MATCH (movie:Movie) WHERE EXISTS { (g:Genre) WHERE (g.name = movie.genre AND EXISTS { (p:Person)-[directed:DIRECTED]->(m:Movie) WHERE m.released > movie.released }) } RETURN movie.title");
	}

	@ParameterizedTest
	@CsvSource(delimiterString = "|",
			textBlock = """
					SELECT p.name FROM Person p WHERE EXISTS (SELECT 1 FROM Person_ACTED_IN_Movie r, Person_DIRECTED_Movie d)                                       | MATCH (p:Person) WHERE EXISTS { MATCH (_start:Person)-[r:ACTED_IN]->(_end:Movie) MATCH (_start_2:Person)-[d:DIRECTED]->(_end_2:Movie) RETURN 1 } RETURN p.name
					SELECT p.name FROM Person p WHERE EXISTS (SELECT 1 FROM Person a JOIN Movie m ON m.id = a.directed, Person b JOIN Movie n ON n.id = b.directed) | MATCH (p:Person) WHERE EXISTS { MATCH (a:Person)-[directed:DIRECTED]->(m:Movie) MATCH (b:Person)-[directed_2:DIRECTED]->(n:Movie) RETURN 1 } RETURN p.name
					SELECT r.role, d.year FROM Person_ACTED_IN_Movie r, Person_DIRECTED_Movie d                                                                    | MATCH (_start:Person)-[r:ACTED_IN]->(_end:Movie), (_start_2:Person)-[d:DIRECTED]->(_end_2:Movie) RETURN r.role, d.year
					SELECT a.name FROM Person a JOIN Movie m ON m.id = a.directed, Person b JOIN Movie n ON n.id = b.directed                                       | MATCH (a:Person)-[directed:DIRECTED]->(m:Movie), (b:Person)-[directed_2:DIRECTED]->(n:Movie) RETURN a.name
					""")
	void generatedNamesShouldBeUniqueInTheirScope(String sql, String expected) {
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(sql)).isEqualTo(expected);
	}

	@Test
	void eachSourceOfASubqueryShouldBeMatchedSeparately() {
		// A single MATCH would not bind the same relationship twice
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(
				"SELECT (SELECT count(*) FROM Person_ACTED_IN_Movie r, Person_ACTED_IN_Movie s WHERE r.role = s.role) AS c FROM Person p"))
			.isEqualTo(
					"MATCH (p:Person) RETURN COUNT { MATCH (_start:Person)-[r:ACTED_IN]->(_end:Movie) MATCH (_start_2:Person)-[s:ACTED_IN]->(_end_2:Movie) WHERE r.role = s.role RETURN 1 } AS c");
	}

	@Test
	void toTimestampShouldKeepTheTimeZoneInPostgreSQL() {
		var postgres = SqlToCypher
			.with(SqlToCypherConfig.builder().withPrettyPrint(false).withSqlDialect(SQLDialect.POSTGRES).build());
		assertThat(postgres
			.translate("SELECT to_timestamp('2024-01-02 12:13:14 +01:00', 'YYYY-MM-DD HH24:MI:SS TZH:TZM')"))
			.isEqualTo("RETURN datetime('2024-01-02 12:13:14 +01:00', 'yyyy-MM-dd HH:mm:ss xxx')");
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR
			.translate("SELECT to_timestamp('2024-01-02 12:13:14', 'YYYY-MM-DD HH24:MI:SS')"))
			.isEqualTo("RETURN localdatetime('2024-01-02 12:13:14', 'yyyy-MM-dd HH:mm:ss')");
		assertThatIllegalArgumentException()
			.isThrownBy(() -> postgres.translate("SELECT to_date('31-12-99', 'DD-MM-YY')"))
			.withMessageContaining("cannot be parsed like PostgreSQL does");
	}

	@Test
	void fieldsQualifiedWithATableShouldResolveAgainstThatTable() {
		// The node alias directed must not resolve to the relationship of type DIRECTED
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(
				"SELECT p.name FROM Person p WHERE EXISTS (SELECT 1 FROM Person d JOIN DIRECTED directed ON directed.id = d.directed WHERE directed.year > 2000)"))
			.isEqualTo(
					"MATCH (p:Person) WHERE EXISTS { (d:Person)-[directed_2:DIRECTED]->(directed:DIRECTED) WHERE directed.year > 2000 } RETURN p.name");
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR
			.translate("SELECT directed.year FROM Person d JOIN DIRECTED directed ON directed.id = d.directed"))
			.isEqualTo("MATCH (d:Person)-[directed_2:DIRECTED]->(directed:DIRECTED) RETURN directed.year");
	}

	@Test
	void millisecondsShouldIncludeTheSecondsInPostgreSQL() {
		var postgres = SqlToCypher
			.with(SqlToCypherConfig.builder().withPrettyPrint(false).withSqlDialect(SQLDialect.POSTGRES).build());
		assertThat(postgres.translate("SELECT EXTRACT(MILLISECOND FROM e.ts) AS ms FROM Events e"))
			.isEqualTo("MATCH (e:Events) RETURN ((e.ts.second * 1000) + (e.ts.nanosecond / 1000000.0)) AS ms");
		assertThat(
				NON_PRETTY_PRINTING_TRANSLATOR.translate("SELECT EXTRACT(MILLISECOND FROM e.ts) AS ms FROM Events e"))
			.isEqualTo("MATCH (e:Events) RETURN e.ts.millisecond AS ms");
	}

	@Test
	void subqueriesMustNotShadowAliasesOfTheWithClauseTheyArePartOf() {
		// Neo4j would not see the alias yet, but Cypher-DSL renders the node of the
		// subquery without its label, as if it was the alias
		assertThatIllegalArgumentException().isThrownBy(() -> NON_PRETTY_PRINTING_TRANSLATOR.translate(
				"SELECT p.name AS m, (SELECT count(*) FROM Movie m) AS c FROM Person p GROUP BY p.name HAVING count(*) > 0"))
			.withMessageContaining("shadows a relationship or an alias of the outer query");
	}

	@Test
	void onlyAliasesOfRelationshipTablesShouldBeBound() {
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR
			.translate("SELECT r.role FROM Person_ACTED_IN_Movie r WHERE EXISTS (SELECT 1 FROM Person_ACTED_IN_Movie)"))
			.isEqualTo(
					"MATCH (_start:Person)-[r:ACTED_IN]->(_end:Movie) WHERE EXISTS { (_start_2:Person)-[person_acted_in_movie:ACTED_IN]->(_end_2:Movie) } RETURN r.role");
	}

	@Test
	void toCharShouldReproduceTheCaseOfNames() {
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(
				"SELECT to_char(e.ts, 'DD-MON-YYYY') AS a, to_char(e.ts, 'FMday') AS b, to_char(e.ts, 'Mon') AS c FROM Events e"))
			.isEqualTo(
					"MATCH (e:Events) RETURN toUpper(format(e.ts, 'dd-MMM-yyyy')) AS a, toLower(format(e.ts, 'EEEE')) AS b, format(e.ts, 'MMM') AS c");
		assertThatIllegalArgumentException()
			.isThrownBy(() -> NON_PRETTY_PRINTING_TRANSLATOR
				.translate("SELECT to_char(e.ts, 'FMDAY, Month') AS a FROM Events e"))
			.withMessageContaining("cannot be reproduced");
		assertThatIllegalArgumentException()
			.isThrownBy(
					() -> NON_PRETTY_PRINTING_TRANSLATOR.translate("SELECT to_char(e.ts, 'Month') AS a FROM Events e"))
			.withMessageContaining("please turn on fill mode with `FM`");
		// PostgreSQL applies FM to the next element only, Oracle (all other dialects)
		// toggles it
		var postgres = SqlToCypher
			.with(SqlToCypherConfig.builder().withPrettyPrint(false).withSqlDialect(SQLDialect.POSTGRES).build());
		assertThat(postgres.translate("SELECT to_char(e.ts, 'FMDD.MM. FMMonth') AS a FROM Events e"))
			.isEqualTo("MATCH (e:Events) RETURN format(e.ts, 'd.MM. MMMM') AS a");
		assertThatIllegalArgumentException()
			.isThrownBy(() -> postgres.translate("SELECT to_char(e.ts, 'FMDD. Month') AS a FROM Events e"))
			.withMessageContaining("please turn on fill mode with `FM`");
		assertThat(
				NON_PRETTY_PRINTING_TRANSLATOR.translate("SELECT to_char(e.ts, 'FMDD.MM. Month') AS a FROM Events e"))
			.isEqualTo("MATCH (e:Events) RETURN format(e.ts, 'd.M. MMMM') AS a");
	}

	@Test
	void generatedNamesShouldNotBeNamesOfTables() {
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(
				"SELECT p.name FROM Person p WHERE EXISTS (SELECT 1 FROM Person d JOIN Movie directed ON directed.id = d.directed)"))
			.isEqualTo(
					"MATCH (p:Person) WHERE EXISTS { (d:Person)-[directed_2:DIRECTED]->(directed:Movie) } RETURN p.name");
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR
			.translate("SELECT d.name FROM Person d JOIN Movie directed ON directed.id = d.directed"))
			.isEqualTo("MATCH (d:Person)-[directed_2:DIRECTED]->(directed:Movie) RETURN d.name");
		// A node with a label matching the type is still a node
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(
				"SELECT p.name FROM Person p WHERE EXISTS (SELECT 1 FROM Person d JOIN DIRECTED directed ON directed.id = d.directed)"))
			.isEqualTo(
					"MATCH (p:Person) WHERE EXISTS { (d:Person)-[directed_2:DIRECTED]->(directed:DIRECTED) } RETURN p.name");
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR
			.translate("SELECT d.name FROM Person d JOIN DIRECTED directed ON directed.id = d.directed"))
			.isEqualTo("MATCH (d:Person)-[directed_2:DIRECTED]->(directed:DIRECTED) RETURN d.name");
	}

	@Test
	void quartersShouldBeAddedAsMonths() {
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate("SELECT DATEADD(quarter, 2, e.ts) AS d FROM Events e"))
			.isEqualTo("MATCH (e:Events) RETURN (e.ts + duration({months: (2 * 3)})) AS d");
	}

	@Test
	void subqueriesMustNotShadowTablesOfAnyEnclosingQuery() {
		assertThatIllegalArgumentException().isThrownBy(() -> NON_PRETTY_PRINTING_TRANSLATOR.translate(
				"SELECT * FROM Person p WHERE EXISTS (SELECT 1 FROM Movie m WHERE EXISTS (SELECT 1 FROM Other p WHERE p.x = m.y))"))
			.withMessageContaining("shadows a table of the outer query");
	}

	@Test
	void fieldsOfSubqueriesShouldNotResolveToAliasesOfTheEnclosingQuery() {
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(
				"SELECT p.name AS name FROM Person p GROUP BY p.name HAVING (SELECT count(*) FROM Movie m WHERE m.name = p.name) > 0"))
			.isEqualTo(
					"MATCH (p:Person) WITH p.name AS name WHERE COUNT { (m:Movie) WHERE m.name = name } > 0 RETURN name");
	}

	@Test
	void fieldsOfIntermediateSubqueriesShouldNotResolveToAliasesOfTheEnclosingQuery() {
		// The unqualified grouping key would match m.name by its name
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(
				"SELECT count(*) AS c FROM Person p GROUP BY name HAVING (SELECT count(*) FROM Movie m WHERE m.year > 2000 AND EXISTS (SELECT 1 FROM Actor a WHERE a.x = m.name)) > 0"))
			.isEqualTo(
					"MATCH (p:Person) WITH count(*) AS c, p.name AS __group_col_0 WHERE COUNT { (m:Movie) WHERE (m.year > 2000 AND EXISTS { (a:Actor) WHERE a.x = m.name }) } > 0 RETURN c");
	}

	@Test
	void relationshipsOfSubqueriesShouldNotReuseNamesOfTheEnclosingQuery() {
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(
				"SELECT p.name FROM Person p JOIN Movie m ON m.id = p.directed WHERE EXISTS (SELECT 1 FROM Person d JOIN Movie m2 ON m2.id = d.directed WHERE m2.released > m.released)"))
			.isEqualTo(
					"MATCH (p:Person)-[directed:DIRECTED]->(m:Movie) WHERE EXISTS { (d:Person)-[directed_2:DIRECTED]->(m2:Movie) WHERE m2.released > m.released } RETURN p.name");
	}

	@Test
	void relationshipsOfSubqueriesShouldNotReuseNamesOfTheirTables() {
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(
				"SELECT p.name FROM Person p JOIN Movie m ON m.id = p.directed WHERE EXISTS (SELECT 1 FROM Person d JOIN Movie directed_2 ON directed_2.id = d.directed)"))
			.isEqualTo(
					"MATCH (p:Person)-[directed:DIRECTED]->(m:Movie) WHERE EXISTS { (d:Person)-[directed_3:DIRECTED]->(directed_2:Movie) } RETURN p.name");
	}

	@Test
	void relationshipsOfNestedSubqueriesShouldNotReuseNamesOfAnyEnclosingQuery() {
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(
				"SELECT p.name FROM Person p JOIN Movie m ON m.id = p.directed WHERE EXISTS (SELECT 1 FROM Person d JOIN Movie m2 ON m2.id = d.directed WHERE EXISTS (SELECT 1 FROM Person e JOIN Movie m3 ON m3.id = e.directed WHERE m3.released > m2.released))"))
			.isEqualTo(
					"MATCH (p:Person)-[directed:DIRECTED]->(m:Movie) WHERE EXISTS { (d:Person)-[directed_2:DIRECTED]->(m2:Movie) WHERE EXISTS { (e:Person)-[directed_3:DIRECTED]->(m3:Movie) WHERE m3.released > m2.released } } RETURN p.name");
	}

	@ParameterizedTest
	@ValueSource(strings = { "SELECT * FROM Movie m", "SELECT 1 FROM Movie m", "SELECT NULL FROM Movie m",
			"SELECT m.title AS t FROM Movie m", "SELECT title FROM Movie m", "SELECT m.* FROM Movie m",
			"SELECT ? FROM Movie m" })
	void existsSubqueriesWithProjectionsWithoutAggregatesShouldWork(String subquery) {
		assertThat(
				NON_PRETTY_PRINTING_TRANSLATOR.translate("SELECT p.name FROM Person p WHERE EXISTS (" + subquery + ")"))
			.startsWith("MATCH (p:Person) WHERE EXISTS { (m:Movie) }");
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"SELECT p.name FROM Person p JOIN Movie m ON m.id = p.directed WHERE EXISTS (SELECT 1 FROM Other directed)",
			"SELECT p.name AS m FROM Person p GROUP BY p.name HAVING (SELECT count(*) FROM Movie m WHERE m.name = p.name) > 0",
			"SELECT r.role FROM Person_ACTED_IN_Movie r WHERE EXISTS (SELECT 1 FROM Movie _start)" })
	void subqueriesMustNotShadowRelationshipsOrAliasesOfTheOuterQuery(String sql) {
		assertThatIllegalArgumentException().isThrownBy(() -> NON_PRETTY_PRINTING_TRANSLATOR.translate(sql))
			.withMessageContaining("shadows a relationship or an alias of the outer query");
	}

	@Test
	void relationshipTablesInSubqueriesShouldUseTheirOwnNodes() {
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(
				"SELECT r.role FROM Person_ACTED_IN_Movie r WHERE EXISTS (SELECT 1 FROM Person_DIRECTED_Movie d WHERE d.year > 2000 AND EXISTS (SELECT 1 FROM Person_LIKES_Movie l))"))
			.isEqualTo(
					"MATCH (_start:Person)-[r:ACTED_IN]->(_end:Movie) WHERE EXISTS { (_start_2:Person)-[d:DIRECTED]->(_end_2:Movie) WHERE (d.year > 2000 AND EXISTS { (_start_3:Person)-[l:LIKES]->(_end_3:Movie) }) } RETURN r.role");
	}

	@Test
	void fieldsOfSubqueriesShouldNotResolveToRelationshipsOfTheEnclosingQuery() {
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(
				"SELECT p.name FROM Person p JOIN Movie m ON m.id = p.directed WHERE EXISTS (SELECT 1 FROM Movie WHERE Movie.released > m.released)"))
			.isEqualTo(
					"MATCH (p:Person)-[directed:DIRECTED]->(m:Movie) WHERE EXISTS { (movie:Movie) WHERE movie.released > m.released } RETURN p.name");
	}

	@Test
	void relationshipsOfSubqueriesShouldNotLeakIntoTheEnclosingQuery() {
		assertThat(NON_PRETTY_PRINTING_TRANSLATOR.translate(
				"SELECT Person.name FROM Person WHERE EXISTS (SELECT 1 FROM Person d JOIN Movie m ON m.id = d.directed WHERE m.released > 2000)"))
			.isEqualTo(
					"MATCH (person:Person) WHERE EXISTS { (d:Person)-[directed:DIRECTED]->(m:Movie) WHERE m.released > 2000 } RETURN person.name");
	}

	@ParameterizedTest
	@ValueSource(strings = { "SELECT * FROM Person p WHERE EXISTS (SELECT 1 FROM Movie m LIMIT 1)",
			"SELECT * FROM Person p WHERE EXISTS (SELECT m.title FROM Movie m GROUP BY m.title)",
			"SELECT * FROM Person p WHERE EXISTS (SELECT 1)",
			"SELECT (SELECT max(m.released) FROM Movie m) FROM Person p",
			"SELECT (SELECT count(DISTINCT m.title) FROM Movie m) FROM Person p",
			"SELECT * FROM Person p WHERE EXISTS (SELECT count(*) FROM Movie m)",
			"SELECT * FROM Person p WHERE EXISTS (SELECT max(m.released) AS r FROM Movie m)",
			"SELECT * FROM Person p WHERE EXISTS (SELECT count(*) + 1 FROM Movie m WHERE 1 = 0)",
			"SELECT * FROM Person p WHERE EXISTS (SELECT coalesce(max(m.released), 0) FROM Movie m)",
			"SELECT * FROM Person p WHERE EXISTS (SELECT upper(m.title) FROM Movie m)",
			"SELECT * FROM Person p WHERE EXISTS (SELECT 1 FROM Movie m LEFT JOIN Person d ON d.id = m.director)",
			"SELECT * FROM Person p WHERE EXISTS (SELECT 1 FROM Movie m RIGHT JOIN Person d ON d.id = m.director)",
			"SELECT * FROM Person p WHERE EXISTS (SELECT 1 FROM Movie m FULL JOIN Person d ON d.id = m.director)",
			"SELECT * FROM Person p WHERE EXISTS (SELECT 1 FROM Person d JOIN Movie m ON m.id = d.directed LEFT JOIN Genre g ON g.id = m.genre)",
			"SELECT (SELECT count(*) FROM Movie m LEFT JOIN Person d ON d.id = m.director) FROM Person p",
			"SELECT (SELECT count(*) OVER () FROM Movie m) FROM Person p",
			"SELECT (SELECT count(*) OVER (PARTITION BY m.title) FROM Movie m) FROM Person p",
			"SELECT (SELECT count(*) OVER w FROM Movie m WINDOW w AS ()) FROM Person p",
			"SELECT * FROM Person p WHERE EXISTS (SELECT 1 FROM Movie m QUALIFY row_number() OVER () = 1)",
			"SELECT * FROM Person p WHERE EXISTS (SELECT 1 FROM Movie m WHERE 1 = 0 UNION SELECT 1 FROM Person q)",
			"SELECT * FROM Person p WHERE EXISTS (SELECT 1 FROM Movie m UNION ALL SELECT 1 FROM Person q)",
			"SELECT * FROM Person p WHERE EXISTS (SELECT 1 FROM Movie m INTERSECT SELECT 1 FROM Person q)",
			"SELECT * FROM Person p WHERE EXISTS (SELECT 1 FROM Movie m EXCEPT SELECT 1 FROM Person q)",
			"SELECT (SELECT count(*) FROM Movie m UNION SELECT count(*) FROM Person q) FROM Person p",
			"SELECT (WITH filtered AS (SELECT * FROM Movie WHERE 1 = 0) SELECT count(*) FROM filtered) AS c FROM Person p",
			"SELECT * FROM Person p WHERE EXISTS (WITH f AS (SELECT * FROM Movie WHERE 1 = 0) SELECT 1 FROM f)" })
	void unsupportedSubqueriesShouldFail(String sql) {
		assertThatIllegalArgumentException().isThrownBy(() -> NON_PRETTY_PRINTING_TRANSLATOR.translate(sql))
			.withMessageStartingWith("Unsupported SQL expression");
	}

	@TestFactory
	Stream<DynamicContainer> directCompare() {

		var like = List.of(
				SqlAndCypher.of("SELECT * FROM blub b WHERE name like '%Test%'",
						"MATCH (b:blub) WHERE b.name CONTAINS 'Test' RETURN *"),
				SqlAndCypher.of("SELECT * FROM blub b WHERE name like '%Test'",
						"MATCH (b:blub) WHERE b.name ENDS WITH 'Test' RETURN *"),
				SqlAndCypher.of("SELECT * FROM blub b WHERE name like 'Test%'",
						"MATCH (b:blub) WHERE b.name STARTS WITH 'Test' RETURN *"),
				SqlAndCypher.of("SELECT * FROM blub b WHERE name like 'This is _ %Test%'",
						"MATCH (b:blub) WHERE b.name =~ 'This is . .*Test.*' RETURN *"),
				SqlAndCypher.of("SELECT * FROM blub b WHERE name like '%'",
						"MATCH (b:blub) WHERE b.name =~ '.*' RETURN *"),
				SqlAndCypher.of("SELECT * FROM blub b WHERE name like '%%'",
						"MATCH (b:blub) WHERE b.name =~ '.*' RETURN *"),
				SqlAndCypher.of("SELECT * FROM blub b WHERE name like '%%%'",
						"MATCH (b:blub) WHERE b.name =~ '.*' RETURN *"),
				SqlAndCypher.of("SELECT * FROM blub b WHERE name like '_'",
						"MATCH (b:blub) WHERE b.name =~ '.' RETURN *"),
				SqlAndCypher.of("SELECT * FROM blub b WHERE name like '__'",
						"MATCH (b:blub) WHERE b.name =~ '..' RETURN *"),
				SqlAndCypher.of("SELECT * FROM blub b WHERE name like '___'",
						"MATCH (b:blub) WHERE b.name =~ '...' RETURN *"),
				SqlAndCypher.of("SELECT * FROM blub b WHERE name like '%_%'",
						"MATCH (b:blub) WHERE b.name =~ '.*..*' RETURN *"),
				SqlAndCypher.of("SELECT * FROM blub b WHERE name like '%ein%schöner%Name%'",
						"MATCH (b:blub) WHERE b.name =~ '.*ein.*schöner.*Name.*' RETURN *"));
		var blog = List.of(
				SqlAndCypher.of("Get all columns from the Customers table.", "SELECT * FROM Customers",
						"MATCH (customers:Customer) RETURN *"),
				SqlAndCypher.of("Get all columns from the Customers table.", "SELECT * FROM Customers c",
						"MATCH (c:Customer) RETURN *"),
				SqlAndCypher.of("Get all columns from the Customers table.", "SELECT c FROM Customers c",
						"MATCH (c:Customer) RETURN c"),
				SqlAndCypher.of("Get the count of all Orders made during 1997.", """
						SELECT COUNT(*)
						FROM Orders o
						WHERE YEAR(OrderDate) = 1997
						""", "MATCH (o:Order) WHERE o.OrderDate.year = 1997 RETURN count(*)"),
				SqlAndCypher.of("Get the count of all Orders made during 1997.", """
						SELECT COUNT(o)
						FROM Orders o
						WHERE YEAR(OrderDate) = 1997
						""", "MATCH (o:Order) WHERE o.OrderDate.year = 1997 RETURN count(o)"),
				SqlAndCypher.of(
						"Get all orders placed on the 19th of May, 1997. (Not a chance without schema figuring out that this is a date)",
						"""
								SELECT *
								FROM Orders
								WHERE OrderDate = '19970319'
								""", "MATCH (orders:Order) WHERE orders.OrderDate = '19970319' RETURN *"),
				SqlAndCypher.of("Create a report for all the orders of 1996 and their Customers.", """
						SELECT *
						FROM Orders o
						INNER JOIN Customers c ON o.CustomerID = c.CustomerID
						WHERE YEAR(o.OrderDate) = 1996
						""",
						"MATCH (o:Order)<-[purchased:PURCHASED]-(c:Customer) WHERE o.OrderDate.year = 1996 RETURN *"),
				SqlAndCypher.of(
						"Create a report for all 1996 orders and their Customers. Return only the Order ID, Order Date, Customer ID, Name, and Country.",
						"""
								SELECT o.OrderID, o.OrderDate, c.CustomerID, c.ContactName, c.Country
								FROM Orders o
								INNER JOIN Customers c ON o.CustomerID = c.CustomerID
								WHERE YEAR(o.OrderDate) = 1996
								""",
						"MATCH (o:Order)<-[purchased:PURCHASED]-(c:Customer) WHERE o.OrderDate.year = 1996 RETURN o.OrderID, o.OrderDate, c.CustomerID, c.ContactName, c.Country"),
				SqlAndCypher.of("Create a report that shows the number of customers from each city.", """
						SELECT c.City, COUNT(*)
						FROM Orders o
						INNER JOIN Customers c ON o.CustomerID = c.CustomerID
						GROUP BY c.City
						""", "MATCH (o:Order)<-[purchased:PURCHASED]-(c:Customer) RETURN c.City, count(*)"),
				SqlAndCypher.of("Insert yourself into the Customers table",
						"""
								INSERT INTO Customers (CustomerID, CompanyName, ContactName, ContactTitle, Address, City, Region, PostalCode, Country, Phone, Fax)
								VALUES ('ILYA1', 'Acme Corp', 'Ilya Verbitskiy', 'Manager', '123 Main St', 'New York', 'NY', '10001', 'USA', '555-1234', '555-5678')
								""",
						"CREATE (customers:Customer {CustomerID: 'ILYA1', CompanyName: 'Acme Corp', ContactName: 'Ilya Verbitskiy', ContactTitle: 'Manager', Address: '123 Main St', City: 'New York', Region: 'NY', PostalCode: '10001', Country: 'USA', Phone: '555-1234', Fax: '555-5678'})"),
				SqlAndCypher.of("Update the phone number.",
						"UPDATE Customers SET Phone = '000-4321' WHERE CustomerID = 'ILYA'",
						"MATCH (customers:Customer) WHERE customers.CustomerID = 'ILYA' SET customers.Phone = '000-4321'"),
				SqlAndCypher.of("Get the top 25 Customers alphabetically by Country and name.", """
						SELECT TOP 25 *
						FROM Customers
						ORDER BY Country, ContactName
						""",
						"MATCH (customers:Customer) RETURN * ORDER BY customers.Country, customers.ContactName LIMIT 25"),
				SqlAndCypher.of("Get the top 25 Countries alphabetically by Country and name.", """
						SELECT TOP 25 Country
						FROM Customers
						ORDER BY Country, ContactName
						""",
						"MATCH (customers:Customer) RETURN customers.Country AS Country ORDER BY customers.Country, customers.ContactName LIMIT 25"),
				SqlAndCypher.of("Get the top 25 Customers alphabetically by Country and name.", """
						SELECT TOP 25 *
						FROM Customers c
						ORDER BY Country, ContactName
						""", "MATCH (c:Customer) RETURN * ORDER BY c.Country, c.ContactName LIMIT 25"),
				SqlAndCypher.of("Get the top 25 Customers alphabetically by Country and name.", """
						SELECT TOP 25 c
						FROM Customers c
						ORDER BY Country, ContactName
						""", "MATCH (c:Customer) RETURN c ORDER BY c.Country, c.ContactName LIMIT 25"));

		return Stream.of(
				DynamicContainer.dynamicContainer("https://verbitskiy.co/blog/neo4j-cypher-cheat-sheet/",
						DynamicTest.stream(blog.stream(), SqlAndCypher::displayName, this::compare)),
				DynamicContainer.dynamicContainer("likeShouldBeHandledNicely",
						DynamicTest.stream(like.stream(), SqlAndCypher::displayName, this::compare)));
	}

	void compare(SqlAndCypher sqlAndCypher) {
		var translator = SqlToCypher.with(SqlToCypherConfig.builder()
			.withTableToLabelMappings(Map.of("Customers", "Customer", "Orders", "Order"))
			.withJoinColumnsToTypeMappings(Map.of("Orders.CustomerID", "PURCHASED"))
			.build());
		assertThat(translator.translate(sqlAndCypher.sql())).isEqualTo(sqlAndCypher.cypher());
	}

	@ParameterizedTest
	@CsvSource(delimiterString = "|", quoteCharacter = '"', textBlock = """
			SELECT * FROM People p
			SELECT name FROM People p
			SELECT name FROM People p ORDER BY name DESC LIMIT 10
			SELECT count(*) FROM People p
			SELECT sum(age) FROM People p
			SELECT min(age), max(age) FROM People p
			SELECT avg(age) FROM People p
			INSERT INTO People (name, age) VALUES ('Alice', 30)
			UPDATE People SET age = 31 WHERE name = 'Alice'
			DELETE FROM People WHERE name = 'Alice'
			""")
	void nonGroupByPathNeverProducesWithClause(String sql) {

		var translator = SqlToCypher.defaultTranslator();
		var result = translator.translate(sql);
		assertThat(result).doesNotContainPattern("\\bWITH\\b");
	}

	@Test
	void registryDoesNotLeakBetweenTranslations() {

		var translator = SqlToCypher.defaultTranslator();
		// First: query with HAVING (activates registry)
		var havingResult = translator.translate("SELECT name FROM People p GROUP BY name HAVING count(*) > 5");
		assertThat(havingResult).contains("WITH").contains("__having_col_0");
		// Second: simple query (should NOT have WITH or alias references)
		var result = translator.translate("SELECT name FROM People p");
		assertThat(result).doesNotContainPattern("\\bWITH\\b");
		assertThat(result).doesNotContain("__with_col_");
		assertThat(result).doesNotContain("__having_col_");
		assertThat(result).isEqualTo("MATCH (p:People) RETURN p.name AS name");
	}

	@ParameterizedTest
	@CsvSource(
			textBlock = """
					SELECT * FROM CountryCountsView NATURAL JOIN Whatever | Cypher-backed views cannot be used with a JOIN clause
					DELETE FROM CountryCountsView                         | Cypher-backed views cannot be deleted from
					UPDATE CountryCountsView SET title = 'asdas'          | Cypher-backed views cannot be updated
					INSERT INTO CountryCountsView (title) VALUES ('x')    | Cypher-backed views cannot be inserted to
					""",
			delimiterString = "|")
	void cbvUsageMustBePreventedEvenWithoutMetadataInSomeCases(String sql, String expectedMessage) {

		var resource = Objects.requireNonNull(this.getClass().getResource("/cbv/default.json")).toString();
		var sqlToCypher = SqlToCypher.with(SqlToCypherConfig.builder().withViewDefinitions(resource).build());
		assertThatIllegalArgumentException().isThrownBy(() -> sqlToCypher.translate(sql)).withMessage(expectedMessage);
	}

	private record SqlAndCypher(String name, String sql, String cypher) {
		static SqlAndCypher of(String name, String sql, String cypher) {
			return new SqlAndCypher(name, sql, cypher);

		}

		static SqlAndCypher of(String sql, String cypher) {
			return new SqlAndCypher(null, sql, cypher);
		}

		String displayName() {
			return Optional.ofNullable(this.name).orElse(this.sql);
		}
	}

	private record Rel(String source, String rel, String target) {
	}

}
