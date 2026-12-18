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

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.neo4j.jdbc.values.Record;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class BoltCursorTests {

	@Test
	void emptyBatchesWithMoreRecordsShouldBeSkipped() throws SQLException {
		var r1 = mock(Record.class);
		var r2 = mock(Record.class);
		var transaction = mock(Neo4jTransaction.class);
		var emptyBatch = batch(true);
		var nextBatch = batch(true, r2);
		given(transaction.pull(any(), anyLong())).willReturn(emptyBatch, nextBatch);
		var batches = new ArrayList<Neo4jTransaction.PullResponse>();

		var cursor = Cursor.of(transaction, mock(Neo4jTransaction.RunResponse.class), -1, 10, batch(true, r1),
				batches::add);

		assertThat(cursor.next()).isTrue();
		assertThat(cursor.getCurrentRecord()).isSameAs(r1);
		assertThat(cursor.next()).isTrue();
		assertThat(cursor.getCurrentRecord()).isSameAs(r2);
		assertThat(cursor.getCurrentRowNum()).isEqualTo(2);
		assertThat(batches).containsExactly(emptyBatch, nextBatch);
	}

	@Test
	void emptyLastBatchShouldEndTheCursor() throws SQLException {
		var r1 = mock(Record.class);
		var transaction = mock(Neo4jTransaction.class);
		var lastBatch = batch(false);
		given(transaction.pull(any(), anyLong())).willReturn(lastBatch);
		var batches = new ArrayList<Neo4jTransaction.PullResponse>();

		var cursor = Cursor.of(transaction, mock(Neo4jTransaction.RunResponse.class), -1, 10, batch(true, r1),
				batches::add);

		assertThat(cursor.next()).isTrue();
		assertThat(cursor.next()).isFalse();
		assertThat(cursor.getCurrentRecord()).isNull();
		assertThat(cursor.getCurrentRowNum()).isEqualTo(1);
		// The summary of the last batch must still be seen
		assertThat(batches).containsExactly(lastBatch);
		assertThat(cursor.next()).isFalse();
		verify(transaction, times(1)).pull(any(), anyLong());
	}

	@Test
	void emptyFirstBatchWithMoreRecordsShouldBeSkipped() throws SQLException {
		var records = IntStream.range(0, 3).mapToObj(i -> mock(Record.class)).toList();
		var transaction = mock(Neo4jTransaction.class);
		var nextBatch = batch(false, records.toArray(Record[]::new));
		given(transaction.pull(any(), anyLong())).willReturn(nextBatch);

		var cursor = Cursor.of(transaction, mock(Neo4jTransaction.RunResponse.class), -1, 10, batch(true), b -> {
		});

		var fetched = new ArrayList<Record>();
		while (cursor.next()) {
			fetched.add(cursor.getCurrentRecord());
		}
		assertThat(fetched).containsExactlyElementsOf(records);
	}

	@Test
	void noMoreBatchesShouldBePulledWhenTheRowLimitIsReached() throws SQLException {
		var transaction = mock(Neo4jTransaction.class);

		var cursor = Cursor.of(transaction, mock(Neo4jTransaction.RunResponse.class), 1, 10,
				batch(true, mock(Record.class)), b -> {
				});

		assertThat(cursor.next()).isTrue();
		assertThat(cursor.next()).isFalse();
		verify(transaction, never()).pull(any(), anyLong());
	}

	private static Neo4jTransaction.PullResponse batch(boolean hasMore, Record... records) {
		var pullResponse = mock(Neo4jTransaction.PullResponse.class);
		given(pullResponse.records()).willReturn(List.of(records));
		given(pullResponse.hasMore()).willReturn(hasMore);
		given(pullResponse.resultSummary()).willReturn(Optional.empty());
		return pullResponse;
	}

}
