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

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.jooq.Query;
import org.jooq.SQLDialect;
import org.jooq.conf.Settings;
import org.jooq.impl.DSL;
import org.jooq.impl.ParserException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.abort;

class IndexedPlaceholdersTests {

	@ParameterizedTest
	@CsvSource(delimiterString = "|", quoteCharacter = '~', nullValues = "n/a", textBlock = """
			DEFAULT  | SELECT 1                                        | :  | SELECT 1
			DEFAULT  | SELECT ?, ?                                     | :  | SELECT :1, :2
			DEFAULT  | SELECT ?, ?                                     | $  | SELECT $1, $2
			DEFAULT  | SELECT DATEADD(day, ?, ?)                       | :  | SELECT DATEADD(day, :1, :2)
			DEFAULT  | SELECT '?', "?", `?`, ?                         | :  | SELECT '?', "?", `?`, :1
			DEFAULT  | SELECT 'it''s ?', ?                             | :  | SELECT 'it''s ?', :1
			DEFAULT  | SELECT "a""?", ?                                | :  | SELECT "a""?", :1
			DEFAULT  | SELECT E'it\\'s ?', e'\\\\', ?                   | :  | SELECT E'it\\'s ?', e'\\\\', :1
			DEFAULT  | SELECT N'it\\'s ?', ?                           | :  | SELECT N'it\\'s ?', :1
			DEFAULT  | SELECT name'?', ?                               | :  | SELECT name'?', :1
			DEFAULT  | SELECT q'[it's ?]', Q'{?}', q'!?!', ?           | :  | SELECT q'[it's ?]', Q'{?}', q'!?!', :1
			DEFAULT  | SELECT ? -- what?                               | :  | SELECT :1 -- what?
			DEFAULT  | SELECT ? // what?                               | :  | SELECT :1 // what?
			DEFAULT  | SELECT ? # what?                                | :  | SELECT :1 # what:2
			MYSQL    | SELECT ? # what?                                | :  | SELECT :1 # what?
			MARIADB  | SELECT ? # what?                                | :  | SELECT :1 # what?
			DEFAULT  | SELECT /* ? */ ?                                | :  | SELECT /* ? */ :1
			DEFAULT  | SELECT /* outer /* inner */ ? */ ?              | :  | SELECT /* outer /* inner */ ? */ :1
			DEFAULT  | SELECT $$?$$, $q$?$q$, ?                        | :  | SELECT $$?$$, $q$?$q$, :1
			DEFAULT  | SELECT $q1$?$q1$, ?                             | :  | SELECT $q1$?$q1$, :1
			DEFAULT  | SELECT $q_1$?$q_1$, ?                           | :  | SELECT $q_1$?$q_1$, :1
			DEFAULT  | SELECT $1$, ?                                   | :  | SELECT $1$, :1
			DEFAULT  | SELECT ?::date, x::int, ?                       | :  | SELECT :1::date, x::int, :2
			DEFAULT  | SELECT DATEADD(day, ?, ?::date)                 | :  | SELECT DATEADD(day, :1, :2::date)
			DEFAULT  | SELECT ?, :a                                    | :  | SELECT ?, :a
			DEFAULT  | SELECT ?, $1                                    | $  | SELECT ?, $1
			DEFAULT  | SELECT ?, '$1'                                  | $  | SELECT $1, '$1'
			DEFAULT  | SELECT ?, $ 1                                   | $  | SELECT $1, $ 1
			DEFAULT  | SELECT x[1], ?                                  | :  | SELECT x[1], :1
			""")
	void shouldNumberIndexedPlaceholders(SQLDialect dialect, String sql, String prefix, String expected) {
		assertThat(IndexedPlaceholders.number(sql, prefix, dialect)).hasValue(expected);
	}

	@Test
	void nullShouldNotBeNumbered() {
		assertThat(IndexedPlaceholders.number(null, ":", SQLDialect.DEFAULT)).isEmpty();
	}

	@ParameterizedTest
	@CsvSource(delimiterString = "|", quoteCharacter = '~', textBlock = """
			SELECT 'unterminated ?
			SELECT "unterminated ?
			SELECT E'unterminated \\' ?
			SELECT q'[unterminated ?
			SELECT /* unterminated ?
			SELECT /* unterminated /* nested */ ?
			SELECT 'it\\'s ?', ?
			SELECT ? AS [a?]
			SELECT x[?] FROM t
			""")
	void unsafeStatementsShouldNotBeNumbered(String sql) {
		assertThat(IndexedPlaceholders.number(sql, ":", SQLDialect.DEFAULT)).isEmpty();
	}

	static Stream<Arguments> numberingShouldMatchTheParser() {
		var statements = List.of("SELECT ? AS a, ? AS b", "SELECT '?' AS a, ? AS b", "SELECT 'it''s ?' AS a, ? AS b",
				"SELECT \"?\" AS a, ? AS b", "SELECT `?` AS a, ? AS b", "SELECT E'it\\'s ?' AS a, ? AS b",
				"SELECT N'?' AS a, ? AS b", "SELECT q'[it's ?]' AS a, ? AS b", "SELECT q'{?}' AS a, ? AS b",
				"SELECT $$?$$ AS a, ? AS b", "SELECT $tag$?$tag$ AS a, ? AS b", "SELECT ? AS a -- ?\n, ? AS b",
				"SELECT ? AS a // ?\n, ? AS b", "SELECT ? AS a # ?\n, ? AS b", "SELECT /* ? */ ? AS a, ? AS b",
				"SELECT /* outer /* ? */ ? */ ? AS a, ? AS b", "SELECT ?::date AS a, CAST(? AS int)::bigint AS b",
				"SELECT x FROM t WHERE x = ? AND y IN (?, ?) AND z LIKE '%?%'", "SELECT ? AS [a?], ? AS b",
				"SELECT x[?] AS a, ? AS b FROM t");
		var dialects = new ArrayList<SQLDialect>();
		dialects.add(SQLDialect.DEFAULT);
		dialects.addAll(SQLDialect.supportedBy(SQLDialect.values()));
		return dialects.stream()
			.distinct()
			.flatMap(dialect -> statements.stream().map(statement -> Arguments.of(dialect, statement)));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource
	void numberingShouldMatchTheParser(SQLDialect dialect, String sql) {
		// The parser uses the parse dialect, not the dialect of the context
		var context = DSL.using(dialect, new Settings().withParseDialect(dialect));
		var parser = context.parser();
		Query original;
		try {
			original = parser.parseQuery(sql);
		}
		catch (ParserException ex) {
			abort("jOOQ cannot parse the statement in " + dialect);
			return;
		}
		var numbered = IndexedPlaceholders.number(sql, ":", dialect).orElse(sql);
		var numberedQuery = parser.parseQuery(numbered);

		// Only the placeholders must have changed
		assertThat(context.render(numberedQuery)).isEqualTo(context.render(original));

		var placeholders = original.getParams().values().stream().filter(p -> !p.isInline()).count();
		var names = numberedQuery.getParams()
			.values()
			.stream()
			.filter(p -> !p.isInline())
			.map(p -> (p.getParamName() != null) ? p.getParamName() : "?")
			.toList();
		if (numbered.equals(sql)) {
			// Statements that cannot be numbered safely must stay as they are
			assertThat(names).hasSize((int) placeholders).containsOnly("?");
		}
		else {
			assertThat(names).containsExactlyElementsOf(
					IntStream.rangeClosed(1, (int) placeholders).mapToObj(Integer::toString).toList());
		}
	}

}
