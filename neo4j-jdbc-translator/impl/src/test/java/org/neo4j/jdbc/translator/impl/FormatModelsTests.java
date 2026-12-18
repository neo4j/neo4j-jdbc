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

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import org.jooq.SQLDialect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNoException;

class FormatModelsTests {

	private static final ZonedDateTime VALUE = ZonedDateTime.of(LocalDateTime.of(2024, 3, 9, 7, 5, 4, 123456789),
			ZoneOffset.ofHoursMinutes(-5, -30));

	@ParameterizedTest
	@CsvSource(delimiterString = "|", quoteCharacter = '~', textBlock = """
			YYYY-MM-DD                  | yyyy-MM-dd                    | 2024-03-09
			yyyy-mm-dd                  | yyyy-MM-dd                    | 2024-03-09
			HH24:MI:SS                  | HH:mm:ss                      | 07:05:04
			HH12:MI:SS AM               | hh:mm:ss a                    | 07:05:04 AM
			SS.MS                       | ss.SSS                        | 04.123
			SS.US                       | ss.SSSSSS                     | 04.123456
			SS.FF                       | ss.SSSSSSSSS                  | 04.123456789
			SS.FF2                      | ss.SS                         | 04.12
			FMDD. FMMM. YYYY            | d. M. yyyy                    | 9. 3. 2024
			FMHH24:MI                   | H:mm                          | 7:05
			Day, Month DD               | EEEE, MMMM dd                 | Saturday, March 09
			DY MON DDD                  | EEE MMM DDD                   | Sat Mar 069
			Q                           | Q                             | 1
			TZH:TZM                     | xxx                           | -05:30
			YYYY "Quarter" Q            | yyyy 'Quarter' Q              | 2024 Quarter 1
			"It's" YYYY                 | 'It''s' yyyy                  | It's 2024
			YYYY [#]                    | yyyy '[#]'                    | 2024 [#]
			YYYY"'"MM                   | yyyy''MM                      | 2024'03
			YYYY"''"MM                  | yyyy''''''MM                  | 2024''03
			YYYY"'s" MM                 | yyyy'''s' MM                  | 2024's 03
			"Straße" YYYY-MM-DD         | 'Straße' yyyy-MM-dd           | Straße 2024-03-09
			"ß" yyyy "ﬃ" mm             | 'ß' yyyy 'ﬃ' MM               | ß 2024 ﬃ 03
			""")
	void shouldConvertFormatModels(String formatModel, String expectedPattern, String expectedValue) {
		var pattern = FormatModels.toDateTimeFormatterPattern(formatModel, SQLDialect.POSTGRES);
		assertThat(pattern).isEqualTo(expectedPattern);
		assertThat(DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH).format(VALUE)).isEqualTo(expectedValue);
	}

	@ParameterizedTest
	@CsvSource(delimiterString = "|", quoteCharacter = '~', textBlock = """
			DD.MM.YYYY                  | dd.MM.yyyy                    | AS_IS | 09.03.2024
			Dy Mon                      | EEE MMM                       | AS_IS | Sat Mar
			DY MON                      | EEE MMM                       | UPPER | SAT MAR
			dy mon                      | EEE MMM                       | LOWER | sat mar
			FMDay, FMMonth DD               | EEEE, MMMM dd                 | AS_IS | Saturday, March 09
			FMDAY, FMMONTH DD               | EEEE, MMMM dd                 | UPPER | SATURDAY, MARCH 09
			FMday, FMmonth dd "at" hh:mi am | EEEE, MMMM dd 'at' hh:mm a     | LOWER | saturday, march 09 at 07:05 am
			HH:MI AM                    | hh:mm a                       | AS_IS | 07:05 AM
			hh:mi am                    | hh:mm a                       | LOWER | 07:05 am
			DD-MON-YYYY HH:MI AM        | dd-MMM-yyyy hh:mm a           | UPPER | 09-MAR-2024 07:05 AM
			Mon "AT" TZR                | MMM 'AT' VV                   | AS_IS | Mar AT -05:30
			""")
	void shouldReproduceTheCaseOfNames(String formatModel, String expectedPattern, FormatModels.TextCase expectedCase,
			String expectedValue) {
		var pattern = FormatModels.toFormatPattern(formatModel, SQLDialect.POSTGRES);
		assertThat(pattern.value()).isEqualTo(expectedPattern);
		assertThat(pattern.textCase()).isEqualTo(expectedCase);
		var formatted = DateTimeFormatter.ofPattern(pattern.value(), Locale.ENGLISH).format(VALUE);
		var converted = switch (pattern.textCase()) {
			case AS_IS -> formatted;
			case UPPER -> formatted.toUpperCase(Locale.ROOT);
			case LOWER -> formatted.toLowerCase(Locale.ROOT);
		};
		assertThat(converted).isEqualTo(expectedValue);
	}

	@ParameterizedTest
	@ValueSource(strings = { "FMDAY, FMMonth", "MON \"at\" YYYY", "mon \"AT\" YYYY", "MON TZR", "mon TZ", "dy AM",
			"mOn", "Am", "DY, Mon" })
	void shouldRejectCasesThatCannotBeReproduced(String formatModel) {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> FormatModels.toFormatPattern(formatModel, SQLDialect.POSTGRES))
			.withMessageContaining("cannot be reproduced");
	}

	@ParameterizedTest
	@ValueSource(strings = { "MONTH", "Month YYYY", "DD. Day", "FMDD Month", "month" })
	void shouldRejectPaddedNames(String formatModel) {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> FormatModels.toFormatPattern(formatModel, SQLDialect.POSTGRES))
			.withMessageContaining("please turn on fill mode with `FM`");
		// Parsing does not depend on padding
		assertThatNoException()
			.isThrownBy(() -> FormatModels.toDateTimeFormatterPattern(formatModel, SQLDialect.POSTGRES));
	}

	@ParameterizedTest
	@CsvSource(delimiterString = "|", quoteCharacter = '~', textBlock = """
			FMDD. Month YYYY, Day "at" HH12:MI AM | d. MMMM yyyy, EEEE 'at' h:m a | 9. March 2024, Saturday at 7:5 AM
			FMDD.MM.YYYY                          | d.M.yyyy                      | 9.3.2024
			FMDD.FMMM.YYYY                        | d.MM.yyyy                     | 9.03.2024
			FMMonth FMDD                          | MMMM dd                       | March 09
			FMHH24:MI:SS                          | H:m:s                         | 7:5:4
			DD FMMonth                            | dd MMMM                       | 09 March
			""")
	void fillModeShouldBeToggledInOtherDialects(String formatModel, String expectedPattern, String expectedValue) {
		// Oracle's semantics, as jOOQ offers no Oracle dialect in its open source edition
		var pattern = FormatModels.toFormatPattern(formatModel, SQLDialect.DEFAULT);
		assertThat(pattern.value()).isEqualTo(expectedPattern);
		assertThat(pattern.textCase()).isEqualTo(FormatModels.TextCase.AS_IS);
		assertThat(DateTimeFormatter.ofPattern(pattern.value(), Locale.ENGLISH).format(VALUE)).isEqualTo(expectedValue);
	}

	@ParameterizedTest
	@ValueSource(strings = { "Month", "DD Day", "FMDD FMMonth", "FMDay FMDY Month" })
	void shouldRejectPaddedNamesWithoutFillModeInOtherDialects(String formatModel) {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> FormatModels.toFormatPattern(formatModel, SQLDialect.DEFAULT))
			.withMessageContaining("please turn on fill mode with `FM`");
	}

	@Test
	void twoDigitYearsShouldOnlyBeParsedIfJavaParsesThemTheSameWay() {
		// PostgreSQL parses 99 as 1999, Java as 2099 like Oracle does in this century
		assertThatIllegalArgumentException()
			.isThrownBy(() -> FormatModels.toDateTimeFormatterPattern("DD.MM.YY", SQLDialect.POSTGRES))
			.withMessageContaining("cannot be parsed like PostgreSQL does");
		assertThat(FormatModels.toDateTimeFormatterPattern("DD.MM.YY", SQLDialect.DEFAULT)).isEqualTo("dd.MM.yy");
		// Formatting is the same
		var pattern = FormatModels.toFormatPattern("DD.MM.YY", SQLDialect.POSTGRES);
		assertThat(pattern.value()).isEqualTo("dd.MM.yy");
		assertThat(DateTimeFormatter.ofPattern(pattern.value(), Locale.ENGLISH).format(VALUE)).isEqualTo("09.03.24");
	}

	@ParameterizedTest
	@ValueSource(strings = { "MONMM", "FF3FF3", "DDDDDD", "MMMON", "YYYYYY" })
	void shouldRejectAdjacentElementsMergingIntoOtherElements(String formatModel) {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> FormatModels.toFormatPattern(formatModel, SQLDialect.POSTGRES))
			.withMessageContaining("please separate them");
	}

	@ParameterizedTest
	@CsvSource(delimiterString = "|", textBlock = """
			YYYYMMDD     | yyyyMMdd      | 20240309
			HH24MISS     | HHmmss        | 070504
			MON-MM       | MMM-MM        | Mar-03
			SSMS         | ssSSS         | 04123
			""")
	void adjacentElementsShouldWorkIfTheyDoNotMerge(String formatModel, String expectedPattern, String expectedValue) {
		var pattern = FormatModels.toFormatPattern(formatModel, SQLDialect.POSTGRES);
		assertThat(pattern.value()).isEqualTo(expectedPattern);
		assertThat(DateTimeFormatter.ofPattern(pattern.value(), Locale.ENGLISH).format(VALUE)).isEqualTo(expectedValue);
	}

	@ParameterizedTest
	@ValueSource(strings = { "999.99", "SSSSS", "IW", "D", "YYY", "\"unterminated", "HH:MI A.M.", "HH:MI p.m." })
	void shouldRejectUnsupportedElements(String formatModel) {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> FormatModels.toDateTimeFormatterPattern(formatModel, SQLDialect.DEFAULT));
	}

}
