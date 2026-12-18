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

import java.util.Optional;
import java.util.Set;

import org.jooq.SQLDialect;

/**
 * Turns the indexed placeholders ({@code ?}) of a SQL statement into named parameters,
 * whose names are their positions in the statement. JDBC binds indexed placeholders by
 * their position, but the translation might visit them in a different order (for example,
 * {@code DATEADD(day, ?, ?)} translates the date before the amount), and jOOQ does not
 * expose the position of a placeholder after parsing.
 * <p>
 * Literals, quoted identifiers and comments are recognized the way jOOQ's parser
 * recognizes them for the given dialect, as it is the parser that will read the result.
 * For statements in which that cannot be done safely, no result is returned.
 *
 * @author Michael J. Simons
 */
final class IndexedPlaceholders {

	/**
	 * Dialects in which jOOQ's parser treats {@code #} as the start of a line comment.
	 */
	private static final Set<SQLDialect> HASH_COMMENT_DIALECTS = Set.of(SQLDialect.MARIADB, SQLDialect.MYSQL);

	/**
	 * Marks a statement that cannot be numbered safely.
	 */
	private static final int UNSAFE = -1;

	private IndexedPlaceholders() {
	}

	/**
	 * Replaces all indexed placeholders outside literals, quoted identifiers and comments
	 * with named parameters, using their position as name. Statements that already
	 * contain named parameters are returned as is, as the indexed placeholders are
	 * numbered after the named parameters in that case.
	 * @param sql the SQL statement
	 * @param namedParamPrefix the prefix of named parameters used by the parser
	 * @param dialect the dialect the parser uses
	 * @return the statement with numbered parameters or the original statement, empty if
	 * the placeholders cannot be numbered safely
	 */
	static Optional<String> number(String sql, String namedParamPrefix, SQLDialect dialect) {
		if (sql == null || sql.indexOf('?') < 0) {
			return Optional.ofNullable(sql);
		}

		var hashComments = dialect != null && HASH_COMMENT_DIALECTS.contains(dialect.family());
		var result = new StringBuilder(sql.length() + 16);
		var index = 0;
		var length = sql.length();
		var i = 0;
		while (i < length) {
			var end = endOfQuotedOrComment(sql, i, hashComments);
			if (end == UNSAFE) {
				return Optional.empty();
			}
			if (end > i) {
				result.append(sql, i, end);
				i = end;
				continue;
			}
			var c = sql.charAt(i);
			if (c == '?') {
				result.append(namedParamPrefix).append(++index);
			}
			else if (sql.startsWith("::", i)) {
				// A cast, not a named parameter
				result.append("::");
				++i;
			}
			else if (isNamedParameter(sql, i, namedParamPrefix)) {
				return Optional.of(sql);
			}
			else {
				result.append(c);
			}
			++i;
		}
		return Optional.of(result.toString());
	}

	/**
	 * Computes the end of a literal, quoted identifier or comment starting at
	 * {@code start}.
	 * @param sql the SQL statement
	 * @param start the position to check
	 * @param hashComments whether {@code #} starts a line comment
	 * @return the position after the literal, identifier or comment, {@code start} if
	 * there is none at {@code start}, or {@link #UNSAFE}
	 */
	private static int endOfQuotedOrComment(String sql, int start, boolean hashComments) {
		var c = sql.charAt(start);
		var next = (start + 1 < sql.length()) ? sql.charAt(start + 1) : 0;
		var startsToken = start == 0 || !isIdentifierPart(sql.charAt(start - 1));
		return switch (c) {
			case '\'' -> endOfQuoted(sql, start, '\'', false);
			case '"', '`' -> endOfQuoted(sql, start, c, false);
			// Escape string constants, in which a backslash escapes the next character
			case 'e', 'E', 'n', 'N' -> (next == '\'' && startsToken) ? endOfQuoted(sql, start + 1, '\'', true) : start;
			case 'q', 'Q' -> (next == '\'' && startsToken) ? endOfAlternativeQuoted(sql, start) : start;
			case '[' -> endOfBrackets(sql, start);
			case '-' -> (next == '-') ? endOfLine(sql, start) : start;
			case '#' -> hashComments ? endOfLine(sql, start) : start;
			case '/' -> (next == '/') ? endOfLine(sql, start) : (next == '*') ? endOfBlockComment(sql, start) : start;
			case '$' -> endOfDollarQuoted(sql, start);
			default -> start;
		};
	}

	private static int endOfQuoted(String sql, int start, char quote, boolean backslashEscapes) {
		var i = start + 1;
		while (i < sql.length()) {
			var c = sql.charAt(i);
			if (backslashEscapes && c == '\\') {
				i += 2;
				continue;
			}
			if (c == quote) {
				// A doubled quote is an escaped quote
				if (i + 1 < sql.length() && sql.charAt(i + 1) == quote) {
					i += 2;
					continue;
				}
				return i + 1;
			}
			++i;
		}
		return UNSAFE;
	}

	/**
	 * Oracle's alternative quoting, such as {@code q'[it's]'}.
	 * @param sql the SQL statement
	 * @param start the position of the {@code q}
	 * @return the end of the literal or {@link #UNSAFE}
	 */
	private static int endOfAlternativeQuoted(String sql, int start) {
		if (start + 2 >= sql.length()) {
			return UNSAFE;
		}
		var delimiter = switch (sql.charAt(start + 2)) {
			case '[' -> ']';
			case '{' -> '}';
			case '(' -> ')';
			case '<' -> '>';
			default -> sql.charAt(start + 2);
		};
		var end = sql.indexOf(delimiter + "'", start + 3);
		return (end < 0) ? UNSAFE : end + 2;
	}

	/**
	 * jOOQ treats brackets as quotes of identifiers ({@code [a b]}), but also parses them
	 * as array subscripts ({@code a[1]}), which cannot be distinguished without parsing
	 * the statement. Brackets containing placeholders are therefore unsafe.
	 * @param sql the SQL statement
	 * @param start the position of the opening bracket
	 * @return the end of the brackets or {@link #UNSAFE}
	 */
	private static int endOfBrackets(String sql, int start) {
		var end = sql.indexOf(']', start + 1);
		if (end < 0) {
			return start;
		}
		return (sql.substring(start + 1, end).indexOf('?') < 0) ? start : UNSAFE;
	}

	private static int endOfLine(String sql, int start) {
		for (var i = start; i < sql.length(); ++i) {
			var c = sql.charAt(i);
			if (c == '\n' || c == '\r') {
				return i + 1;
			}
		}
		return sql.length();
	}

	/**
	 * Block comments can be nested, as in the SQL standard and PostgreSQL.
	 * @param sql the SQL statement
	 * @param start the position of the opening {@code /*}
	 * @return the end of the comment or {@link #UNSAFE}
	 */
	private static int endOfBlockComment(String sql, int start) {
		var depth = 0;
		var i = start;
		while (i < sql.length() - 1) {
			if (sql.charAt(i) == '/' && sql.charAt(i + 1) == '*') {
				++depth;
				i += 2;
			}
			else if (sql.charAt(i) == '*' && sql.charAt(i + 1) == '/') {
				i += 2;
				if (--depth == 0) {
					return i;
				}
			}
			else {
				++i;
			}
		}
		return UNSAFE;
	}

	/**
	 * Dollar quoted literals, such as {@code $$text$$} or {@code $tag$text$tag$}. Like
	 * jOOQ, a tag consists of characters that are valid in Java identifiers, and a dollar
	 * sign without a matching closing tag does not start a literal.
	 * @param sql the SQL statement
	 * @param start the position of the opening dollar sign
	 * @return the end of the literal or {@code start} if there is none
	 */
	private static int endOfDollarQuoted(String sql, int start) {
		var i = start + 1;
		while (i < sql.length() && sql.charAt(i) != '$' && Character.isJavaIdentifierPart(sql.charAt(i))) {
			++i;
		}
		if (i >= sql.length() || sql.charAt(i) != '$') {
			return start;
		}
		var tag = sql.substring(start, i + 1);
		var end = sql.indexOf(tag, i + 1);
		return (end < 0) ? start : end + tag.length();
	}

	private static boolean isNamedParameter(String sql, int start, String namedParamPrefix) {
		var next = start + namedParamPrefix.length();
		return sql.startsWith(namedParamPrefix, start) && next < sql.length() && isIdentifierPart(sql.charAt(next));
	}

	private static boolean isIdentifierPart(char c) {
		return Character.isLetterOrDigit(c) || c == '_';
	}

}
