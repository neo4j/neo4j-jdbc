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
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.jooq.SQLDialect;

/**
 * Converts SQL datetime format models, as used by {@code TO_CHAR}, {@code TO_DATE} and
 * {@code TO_TIMESTAMP} in Oracle and PostgreSQL, into patterns as understood by
 * {@code java.time.format.DateTimeFormatter}, which are used by Neo4j's {@code format()}
 * function and the temporal functions that parse a string with a pattern.
 * <p>
 * The fill mode prefix {@code FM} follows PostgreSQL in the PostgreSQL dialects, where it
 * suppresses padding of the next element only, and Oracle in all other dialects (jOOQ
 * offers no Oracle dialect in its open source edition), where it toggles the fill mode
 * for all following elements.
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

	/**
	 * Elements producing names, whose case follows the case of the element (for example,
	 * {@code MON} produces {@code MAR}, {@code Mon} produces {@code Mar}).
	 */
	private static final Set<String> NAMES = Set.of("MONTH", "MON", "DAY", "DY");

	/**
	 * Meridian indicators, Java produces them in upper case only.
	 */
	private static final Set<String> MERIDIAN_INDICATORS = Set.of("AM", "PM");

	/**
	 * Elements producing names of time zones, whose case cannot be changed.
	 */
	private static final Set<String> TIME_ZONE_NAMES = Set.of("TZR", "TZ");

	/**
	 * Elements producing names that SQL pads with blanks to the length of the longest
	 * name, unless prefixed with {@code FM}.
	 */
	private static final Set<String> PADDED_NAMES = Set.of("MONTH", "DAY");

	/**
	 * Families of dialects that are compatible with PostgreSQL, in which {@code FM} only
	 * applies to the next element.
	 */
	private static final Set<SQLDialect> POSTGRESQL_DIALECTS = Set.of(SQLDialect.POSTGRES, SQLDialect.YUGABYTEDB);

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
	 * Converts a SQL format model into a {@code DateTimeFormatter} pattern for parsing.
	 * Parsing does not depend on the case of the elements.
	 * @param formatModel the format model to convert
	 * @param dialect the dialect of the format model
	 * @return an equivalent pattern
	 * @throws IllegalArgumentException if the format model contains elements that cannot
	 * be translated
	 */
	static String toDateTimeFormatterPattern(String formatModel, SQLDialect dialect) {
		return convert(formatModel, dialect, EnumSet.allOf(TextCase.class), false);
	}

	/**
	 * Converts a SQL format model into a {@code DateTimeFormatter} pattern for
	 * formatting. In SQL, the case of names of months and days and of meridian indicators
	 * follows the case of the elements. Java produces them in title case (meridian
	 * indicators in upper case), so upper or lower case requires converting the formatted
	 * value, which is only possible if no other text of the value changes by that. SQL
	 * pads names of months and days with blanks unless fill mode is on, Java does not, so
	 * fill mode must be on for them.
	 * @param formatModel the format model to convert
	 * @param dialect the dialect of the format model
	 * @return an equivalent pattern and the case conversion it requires
	 * @throws IllegalArgumentException if the format model contains elements that cannot
	 * be translated, elements whose case cannot be reproduced or padded names
	 */
	static FormatPattern toFormatPattern(String formatModel, SQLDialect dialect) {
		var possibleCases = EnumSet.allOf(TextCase.class);
		var pattern = convert(formatModel, dialect, possibleCases, true);
		for (var textCase : TextCase.values()) {
			if (possibleCases.contains(textCase)) {
				return new FormatPattern(pattern, textCase);
			}
		}
		throw new IllegalArgumentException(
				"The case of the elements in datetime format model `" + formatModel + "` cannot be reproduced");
	}

	/**
	 * Converts the format model and removes the case conversions from
	 * {@code possibleCases} that would not reproduce the SQL result.
	 * @param formatModel the format model to convert
	 * @param dialect the dialect of the format model
	 * @param possibleCases the possible case conversions, will be modified
	 * @param formatting whether the pattern is used for formatting
	 * @return the converted pattern
	 */
	@SuppressWarnings("squid:S3776") // Yep, this is complex.
	private static String convert(String formatModel, SQLDialect dialect, Set<TextCase> possibleCases,
			boolean formatting) {
		var postgreSQL = dialect != null && POSTGRESQL_DIALECTS.contains(dialect.family());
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
				restrictByText(formatModel.substring(i + 1, end), possibleCases);
				i = end + 1;
				continue;
			}
			if (c == '\'' || RESERVED_CHARACTERS.indexOf(c) >= 0) {
				literal.append(c);
				++i;
				continue;
			}
			if (startsWithIgnoreCase(formatModel, "FM", i)) {
				fillMode = postgreSQL || !fillMode;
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
				// PostgreSQL parses two-digit years into the year nearest to 2020, Java
				// into
				// 2000 to 2099, as Oracle does for the current century
				if (!formatting && postgreSQL && "YY".equals(element)) {
					throw new IllegalArgumentException("Element `YY` in datetime format model `" + formatModel
							+ "` cannot be parsed like PostgreSQL does, please use `YYYY`");
				}
				// Java does not pad names
				if (formatting && !fillMode && PADDED_NAMES.contains(element)) {
					throw new IllegalArgumentException("Padded element `" + element + "` in datetime format model `"
							+ formatModel + "` is not supported, please turn on fill mode with `FM`");
				}
				var pattern = fillMode ? UNPADDED.getOrDefault(replacement, replacement) : replacement;
				// Adjacent elements must not merge into a different Java pattern element,
				// such as MON and MM into MMMMM
				if (!result.isEmpty() && result.charAt(result.length() - 1) == pattern.charAt(0)) {
					throw new IllegalArgumentException("Adjacent elements in datetime format model `" + formatModel
							+ "` cannot be translated, please separate them");
				}
				result.append(pattern);
				restrictByElement(element, formatModel.substring(i, i + element.length()), possibleCases);
				i += element.length();
			}
			else if (Character.isLetterOrDigit(c)) {
				throw unsupported(formatModel, String.valueOf(c));
			}
			else {
				result.append(c);
				++i;
			}
			if (postgreSQL) {
				fillMode = false;
			}
		}
		appendLiteral(result, literal);
		return result.toString();
	}

	/**
	 * Literal text must not change when the formatted value is converted.
	 * @param text the literal text
	 * @param possibleCases the possible case conversions
	 */
	private static void restrictByText(String text, Set<TextCase> possibleCases) {
		if (!text.equals(text.toUpperCase(Locale.ROOT))) {
			possibleCases.remove(TextCase.UPPER);
		}
		if (!text.equals(text.toLowerCase(Locale.ROOT))) {
			possibleCases.remove(TextCase.LOWER);
		}
	}

	@SuppressWarnings("squid:S3776") // Yep, this is complex.
	private static void restrictByElement(String element, String token, Set<TextCase> possibleCases) {
		if (TIME_ZONE_NAMES.contains(element)) {
			possibleCases.retainAll(
					("TZ".equals(element) && "tz".equals(token)) ? Set.of(TextCase.LOWER) : Set.of(TextCase.AS_IS));
			return;
		}
		var isUpperCase = token.equals(token.toUpperCase(Locale.ROOT));
		var isLowerCase = token.equals(token.toLowerCase(Locale.ROOT));
		var isTitleCase = !isUpperCase && Character.isUpperCase(token.charAt(0))
				&& token.substring(1).equals(token.substring(1).toLowerCase(Locale.ROOT));
		if (NAMES.contains(element)) {
			if (isUpperCase) {
				possibleCases.retainAll(Set.of(TextCase.UPPER));
			}
			else if (isLowerCase) {
				possibleCases.retainAll(Set.of(TextCase.LOWER));
			}
			else {
				possibleCases.retainAll(isTitleCase ? Set.of(TextCase.AS_IS) : Set.<TextCase>of());
			}
		}
		else if (MERIDIAN_INDICATORS.contains(element)) {
			if (isUpperCase) {
				possibleCases.retainAll(Set.of(TextCase.AS_IS, TextCase.UPPER));
			}
			else {
				possibleCases.retainAll(isLowerCase ? Set.of(TextCase.LOWER) : Set.<TextCase>of());
			}
		}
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

	/**
	 * The case conversion a formatted value needs to match the SQL result.
	 */
	enum TextCase {

		/**
		 * The formatted value is used as is.
		 */
		AS_IS,

		/**
		 * The formatted value is converted to upper case.
		 */
		UPPER,

		/**
		 * The formatted value is converted to lower case.
		 */
		LOWER

	}

	/**
	 * A pattern for formatting temporal values and the case conversion the formatted
	 * value needs.
	 *
	 * @param value the pattern
	 * @param textCase the case conversion
	 */
	record FormatPattern(String value, TextCase textCase) {
	}

}
