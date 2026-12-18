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

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class FormatModelsTests {

	private static final ZonedDateTime VALUE = ZonedDateTime.of(LocalDateTime.of(2024, 3, 9, 7, 5, 4, 123456789),
			ZoneOffset.ofHoursMinutes(-5, -30));

	@ParameterizedTest
	@CsvSource(delimiterString = "|", quoteCharacter = '~', textBlock = """
			YYYY-MM-DD                  | yyyy-MM-dd                    | 2024-03-09
			yyyy-mm-dd                  | yyyy-MM-dd                    | 2024-03-09
			DD.MM.YY                    | dd.MM.yy                      | 09.03.24
			HH24:MI:SS                  | HH:mm:ss                      | 07:05:04
			HH12:MI:SS AM               | hh:mm:ss a                    | 07:05:04 AM
			HH:MI P.M.                  | hh:mm a                       | 07:05 AM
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
		var pattern = FormatModels.toDateTimeFormatterPattern(formatModel);
		assertThat(pattern).isEqualTo(expectedPattern);
		assertThat(DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH).format(VALUE)).isEqualTo(expectedValue);
	}

	@ParameterizedTest
	@ValueSource(strings = { "999.99", "SSSSS", "IW", "D", "YYY", "\"unterminated" })
	void shouldRejectUnsupportedElements(String formatModel) {
		assertThatIllegalArgumentException().isThrownBy(() -> FormatModels.toDateTimeFormatterPattern(formatModel));
	}

}
