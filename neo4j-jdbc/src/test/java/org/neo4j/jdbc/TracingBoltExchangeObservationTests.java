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
package org.neo4j.jdbc;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.neo4j.jdbc.tracing.Neo4jSpan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

class TracingBoltExchangeObservationTests {

	private final Neo4jSpan span = mock(Neo4jSpan.class);

	private final TracingBoltExchangeObservation observation = new TracingBoltExchangeObservation(this.span);

	@Test
	void shouldRequireASpan() {

		assertThatExceptionOfType(NullPointerException.class)
			.isThrownBy(() -> new TracingBoltExchangeObservation(null));
	}

	@Test
	void onWriteShouldNotTouchTheSpan() {

		assertThat(this.observation.onWrite("RUN")).isSameAs(this.observation);
		verifyNoInteractions(this.span);
	}

	@Test
	void onRecordShouldBeANoop() {

		assertThat(this.observation.onRecord()).isSameAs(this.observation);
		verifyNoInteractions(this.span);
	}

	@Test
	void onSummaryShouldAnnotate() {

		assertThat(this.observation.onSummary("SUCCESS")).isSameAs(this.observation);

		verify(this.span).annotate("SUCCESS summary");
		verifyNoMoreInteractions(this.span);
	}

	@Test
	void errorShouldBeDelegated() {

		var failure = new IllegalStateException("boom");
		assertThat(this.observation.error(failure)).isSameAs(this.observation);

		verify(this.span).error(failure);
		verifyNoMoreInteractions(this.span);
	}

	@Test
	void stopShouldNotAddTagsWithoutWrittenMessages() {

		this.observation.onRecord();
		this.observation.stop();

		verify(this.span).end(Map.of());
		verify(this.span, never()).annotate(anyString());
	}

	@Test
	void stopShouldAddAllWrittenMessagesInOrder() {

		this.observation.onWrite("RUN").onRecord().onWrite("PULL");
		this.observation.stop();

		assertThat(endTags()).containsExactly(entry("neo4j.bolt.messages", "[RUN, PULL]"));
	}

	@Test
	void stopShouldAddDuplicateMessagesTwice() {

		this.observation.onWrite("RUN");
		this.observation.onWrite("RUN");
		this.observation.stop();

		assertThat(endTags()).containsExactly(entry("neo4j.bolt.messages", "[RUN, RUN]"));
	}

	@SuppressWarnings("unchecked")
	private Map<String, String> endTags() {
		var captor = ArgumentCaptor.forClass(Map.class);
		verify(this.span).end(captor.capture());
		return captor.getValue();
	}

}
