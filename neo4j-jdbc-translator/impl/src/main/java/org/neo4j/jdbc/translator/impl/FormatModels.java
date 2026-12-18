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

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Converts SQL datetime format models, as used by {@code TO_CHAR}, {@code TO_DATE} and
 * {@code TO_TIMESTAMP} in Oracle and PostgreSQL, into patterns as understood by
 * {@code java.time.format.DateTimeFormatter}, which are used by Neo4j's {@code format()}
 * function and the temporal functions that parse a string with a pattern.
 *
 * @author Michael J. Simons
 */
final class FormatModels {

	/**
	 * Supported elements of a format model, matched case-insensitive and in order, so
	 * that longer elements must come before shorter elements with the same prefix.
	 */
	private static final Map<String, String> ELEMENTS;

	/**
	 * Replacements for elements prefixed with {@code FM}, which suppresses padding.
	 */
	private static final Map<String, String> UNPADDED = Map.of("dd", "d", "MM", "M", "HH", "H", "hh", "h", "mm", "m",
			"ss", "s", "DDD", "D");

	private static final String RESERVED_CHARACTERS = "[]{}#";

	static {
		var elements = new LinkedHashMap<String, String>();
		elements.put("HH24", "HH");
		elements.put("HH12", "hh");
		elements.put("HH", "hh");
		elements.put("MI", "mm");
		// Seconds past midnight, an empty replacement marks the element as unsupported
		elements.put("SSSS", "");
		elements.put("SS", "ss");
		elements.put("MS", "SSS");
		elements.put("US", "SSSSSS");
		for (int i = 9; i >= 1; --i) {
			elements.put("FF" + i, "S".repeat(i));
		}
		elements.put("FF", "S".repeat(9));
		elements.put("A.M.", "a");
		elements.put("P.M.", "a");
		elements.put("AM", "a");
		elements.put("PM", "a");
		elements.put("YYYY", "yyyy");
		elements.put("YY", "yy");
		elements.put("MONTH", "MMMM");
		elements.put("MON", "MMM");
		elements.put("MM", "MM");
		elements.put("DAY", "EEEE");
		elements.put("DDD", "DDD");
		elements.put("DD", "dd");
		elements.put("DY", "EEE");
		elements.put("Q", "Q");
		elements.put("TZH:TZM", "xxx");
		elements.put("TZR", "VV");
		elements.put("TZ", "z");
		ELEMENTS = Collections.unmodifiableMap(elements);
	}

	/**
	 * Converts a SQL format model into a {@code DateTimeFormatter} pattern.
	 * @param formatModel the format model to convert
	 * @return an equivalent pattern
	 * @throws IllegalArgumentException if the format model contains elements that cannot
	 * be translated
	 */
	@SuppressWarnings("squid:S3776") // Yep, this is complex.
	static String toDateTimeFormatterPattern(String formatModel) {
		var result = new StringBuilder();
		// Literal text is collected and quoted as a whole, as two quotes in a row inside
		// a quoted section would be an escaped quote
		var literal = new StringBuilder();
		var fillMode = false;
		int i = 0;
		while (i < formatModel.length()) {
			var c = formatModel.charAt(i);
			if (c == '"') {
				var end = formatModel.indexOf('"', i + 1);
				if (end < 0) {
					throw new IllegalArgumentException("Unterminated literal in format model `" + formatModel + "`");
				}
				literal.append(formatModel, i + 1, end);
				i = end + 1;
				continue;
			}
			if (c == '\'' || RESERVED_CHARACTERS.indexOf(c) >= 0) {
				literal.append(c);
				++i;
				continue;
			}
			if (startsWithIgnoreCase(formatModel, "FM", i)) {
				fillMode = true;
				i += 2;
				continue;
			}

			appendLiteral(result, literal);
			var element = findElement(formatModel, i);
			if (element != null) {
				var replacement = ELEMENTS.get(element);
				if (replacement.isEmpty()) {
					throw unsupported(formatModel, element);
				}
				result.append(fillMode ? UNPADDED.getOrDefault(replacement, replacement) : replacement);
				i += element.length();
			}
			else if (Character.isLetterOrDigit(c)) {
				throw unsupported(formatModel, String.valueOf(c));
			}
			else {
				result.append(c);
				++i;
			}
			fillMode = false;
		}
		appendLiteral(result, literal);
		return result.toString();
	}

	private static void appendLiteral(StringBuilder result, StringBuilder literal) {
		if (literal.isEmpty()) {
			return;
		}
		// A single apostrophe outside a quoted section is written as two apostrophes,
		// while two apostrophes in a row in a quoted section are one apostrophe, so
		// apostrophe-only text longer than one character must be quoted
		if ("'".contentEquals(literal)) {
			result.append("''");
		}
		else {
			result.append('\'').append(literal.toString().replace("'", "''")).append('\'');
		}
		literal.setLength(0);
	}

	/**
	 * Finds the element at the given offset. The elements are matched case-insensitively
	 * against the format model itself and not against an upper case copy of it, as
	 * converting to upper case might change the length of the text (for example,
	 * {@code ß} becomes {@code SS}).
	 * @param formatModel the format model
	 * @param offset the offset to look at
	 * @return the element or {@literal null} if there is none at the offset
	 */
	private static String findElement(String formatModel, int offset) {
		for (var element : ELEMENTS.keySet()) {
			if (startsWithIgnoreCase(formatModel, element, offset)) {
				return element;
			}
		}
		return null;
	}

	private static boolean startsWithIgnoreCase(String value, String prefix, int offset) {
		return value.regionMatches(true, offset, prefix, 0, prefix.length());
	}

	private static IllegalArgumentException unsupported(String formatModel, String element) {
		return new IllegalArgumentException(
				"Unsupported element `" + element + "` in datetime format model `" + formatModel + "`");
	}

	private FormatModels() {
	}

}
