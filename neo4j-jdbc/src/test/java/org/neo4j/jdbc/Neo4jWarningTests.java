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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.sql.SQLWarning;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.neo4j.bolt.connection.values.Value;
import org.neo4j.jdbc.values.Values;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

class Neo4jWarningTests {

	private static final String MISSING_LABEL = "warn: label does not exist. The label `DoesNotExists` does not exist in database `neo4j`. Verify that the spelling is correct.";

	/**
	 * Turns a Java object into a Bolt value, the driver values implement the Bolt value
	 * API.
	 * @param object the object to convert
	 * @return a Bolt value
	 */
	private static Value bolt(Object object) {
		return (Value) Values.value(object);
	}

	private static Map<String, Value> statuses(Object... statuses) {
		return Map.of("statuses", bolt(List.of(statuses)));
	}

	private static Map<String, Object> missingLabelStatus() {
		return Map.of("gql_status", "01N50", "status_description", MISSING_LABEL, "diagnostic_record",
				Map.of("OPERATION", "", "OPERATION_CODE", "0", "CURRENT_SCHEMA", "/", "_severity", "WARNING",
						"_classification", "UNRECOGNIZED", "_position", Map.of("line", 1L)));
	}

	private static Map<String, Object> status(String gqlStatus) {
		return Map.of("gql_status", gqlStatus, "status_description", "note: " + gqlStatus);
	}

	private static Map<String, Object> notification(String code, String severity, String category) {
		var notification = new HashMap<String, Object>();
		notification.put("code", code);
		notification.put("title", "The provided label is not in the database.");
		notification.put("description", "One of the labels in your query is not available in the database.");
		if (severity != null) {
			notification.put("severity", severity);
		}
		if (category != null) {
			notification.put("category", category);
		}
		return notification;
	}

	@Test
	void nullMetadataShouldYieldNoWarnings() {
		assertThat(Neo4jWarning.fromSummaryMetadata(null)).isEmpty();
	}

	@Test
	void metadataWithoutStatusesOrNotificationsShouldYieldNoWarnings() {
		assertThat(Neo4jWarning.fromSummaryMetadata(Map.of())).isEmpty();
		assertThat(Neo4jWarning.fromSummaryMetadata(Map.of("t_last", bolt(1L), "db", bolt("neo4j")))).isEmpty();
	}

	@Test
	void emptyStatusesShouldYieldNoWarnings() {
		assertThat(Neo4jWarning.fromSummaryMetadata(statuses())).isEmpty();
	}

	@Test
	void warningsShouldBeCreatedFromStatuses() {
		var warnings = Neo4jWarning.fromSummaryMetadata(statuses(missingLabelStatus()));

		assertThat(warnings).singleElement().satisfies(warning -> {
			assertThat(warning.getMessage()).isEqualTo(MISSING_LABEL);
			assertThat(warning.getSQLState()).isEqualTo("01N50");
			assertThat(warning.getErrorCode()).isZero();
			assertThat(warning.getCause()).isNull();
			assertThat((Object) warning.getNextWarning()).isNull();
			assertThat((Object) warning).isInstanceOf(GqlStatusObject.class);

			var gqlStatusObject = (GqlStatusObject) warning;
			assertThat(gqlStatusObject.gqlStatus()).isEqualTo("01N50");
			assertThat(gqlStatusObject.statusDescription()).isEqualTo(MISSING_LABEL);
			assertThat(gqlStatusObject.cause()).isEmpty();
			assertThat(gqlStatusObject.diagnosticRecord())
				.containsOnlyKeys("OPERATION", "OPERATION_CODE", "CURRENT_SCHEMA", "_severity", "_classification",
						"_position")
				.containsEntry("OPERATION", "")
				.containsEntry("OPERATION_CODE", "0")
				.containsEntry("CURRENT_SCHEMA", "/")
				.containsEntry("_severity", "WARNING")
				.containsEntry("_classification", "UNRECOGNIZED")
				.containsEntry("_position", "{line=1}");
		});
	}

	@ParameterizedTest
	@ValueSource(strings = { "00000", "00001", "00N00", "02000", "02N42" })
	void successAndNoDataStatusesShouldBeIgnored(String gqlStatus) {
		assertThat(Neo4jWarning.fromSummaryMetadata(statuses(status(gqlStatus)))).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "01N01", "01N50", "01N51", "03N90", "03N91" })
	void warningsAndInformationalStatusesShouldBeRetained(String gqlStatus) {
		assertThat(Neo4jWarning.fromSummaryMetadata(statuses(status(gqlStatus)))).singleElement()
			.extracting(SQLWarning::getSQLState)
			.isEqualTo(gqlStatus);
	}

	@Test
	void statusesShouldBeFilteredAndKeepTheirOrder() {
		var warnings = Neo4jWarning.fromSummaryMetadata(
				statuses(status("00000"), status("03N90"), status("02000"), status("01N50"), status("01N51")));

		assertThat(warnings).extracting(SQLWarning::getSQLState).containsExactly("03N90", "01N50", "01N51");
	}

	@Test
	void statusesWithoutGqlStatusShouldBeIgnored() {
		var withNullStatus = new HashMap<String, Object>();
		withNullStatus.put("gql_status", null);
		withNullStatus.put("status_description", "n/a");

		var warnings = Neo4jWarning
			.fromSummaryMetadata(statuses(Map.of("status_description", "n/a"), withNullStatus, status("01N50")));

		assertThat(warnings).extracting(SQLWarning::getSQLState).containsExactly("01N50");
	}

	@Test
	void statusesWithoutDescriptionShouldHaveNoMessage() {
		var warnings = Neo4jWarning.fromSummaryMetadata(statuses(Map.of("gql_status", "01N50")));

		assertThat(warnings).singleElement().satisfies(warning -> {
			assertThat(warning.getMessage()).isNull();
			assertThat(warning.getSQLState()).isEqualTo("01N50");
			assertThat(((GqlStatusObject) warning).statusDescription()).isNull();
			assertThat(((GqlStatusObject) warning).diagnosticRecord()).isEmpty();
		});
	}

	@Test
	void invalidDiagnosticRecordsShouldBeIgnored() {
		var withNullRecord = new HashMap<String, Object>(status("01N50"));
		withNullRecord.put("diagnostic_record", null);
		var withStringRecord = new HashMap<String, Object>(status("01N51"));
		withStringRecord.put("diagnostic_record", "not a map");

		var warnings = Neo4jWarning.fromSummaryMetadata(statuses(withNullRecord, withStringRecord));

		assertThat(warnings).hasSize(2)
			.allSatisfy(warning -> assertThat(((GqlStatusObject) warning).diagnosticRecord()).isEmpty());
	}

	@Test
	void nullEntriesInDiagnosticRecordsShouldBeSkipped() {
		var diagnosticRecord = new HashMap<String, Object>();
		diagnosticRecord.put("_severity", "WARNING");
		diagnosticRecord.put("_position", null);
		var status = new HashMap<String, Object>(status("01N50"));
		status.put("diagnostic_record", diagnosticRecord);

		var warnings = Neo4jWarning.fromSummaryMetadata(statuses(status));

		assertThat(warnings).singleElement()
			.satisfies(warning -> assertThat(((GqlStatusObject) warning).diagnosticRecord())
				.containsExactly(Map.entry("_severity", "WARNING")));
	}

	@Test
	void statusesShouldTakePrecedenceOverNotifications() {
		var metadata = Map.of("statuses", bolt(List.of(status("01N50"))), "notifications", bolt(List
			.of(notification("Neo.ClientNotification.Statement.UnknownLabelWarning", "WARNING", "UNRECOGNIZED"))));

		assertThat(Neo4jWarning.fromSummaryMetadata(metadata)).extracting(SQLWarning::getSQLState)
			.containsExactly("01N50");
	}

	@Test
	void statusesThatAreNoListShouldBeIgnored() {
		var metadata = Map.of("statuses", bolt("01N50"), "notifications", bolt(List
			.of(notification("Neo.ClientNotification.Statement.UnknownLabelWarning", "WARNING", "UNRECOGNIZED"))));

		assertThat(Neo4jWarning.fromSummaryMetadata(metadata)).singleElement()
			.extracting(SQLWarning::getSQLState)
			.isEqualTo("01000");
	}

	@Test
	void notificationsThatAreNoListShouldBeIgnored() {
		assertThat(Neo4jWarning.fromSummaryMetadata(Map.of("notifications", bolt("oops")))).isEmpty();
	}

	@Test
	void warningsShouldBeCreatedFromNotifications() {
		var metadata = Map.of("notifications", bolt(List
			.of(notification("Neo.ClientNotification.Statement.UnknownLabelWarning", "WARNING", "UNRECOGNIZED"))));

		var warnings = Neo4jWarning.fromSummaryMetadata(metadata);

		assertThat(warnings).singleElement().satisfies(warning -> {
			assertThat(warning.getMessage()).isEqualTo(
					"The provided label is not in the database. (Neo.ClientNotification.Statement.UnknownLabelWarning): One of the labels in your query is not available in the database.");
			assertThat(warning.getSQLState()).isEqualTo("01000");
			assertThat(warning.getErrorCode()).isZero();
			assertThat((Object) warning.getNextWarning()).isNull();

			var gqlStatusObject = (GqlStatusObject) warning;
			assertThat(gqlStatusObject.gqlStatus()).isEqualTo("01000");
			assertThat(gqlStatusObject.statusDescription())
				.isEqualTo("One of the labels in your query is not available in the database.");
			assertThat(gqlStatusObject.cause()).isEmpty();
			assertThat(gqlStatusObject.diagnosticRecord()).containsOnly(Map.entry("_severity", "WARNING"),
					Map.entry("_classification", "UNRECOGNIZED"));
		});
	}

	@Test
	void informationalNotificationsShouldHaveNoSqlState() {
		var metadata = Map.of("notifications", bolt(List
			.of(notification("Neo.ClientNotification.Statement.CartesianProduct", "INFORMATION", "PERFORMANCE"))));

		var warnings = Neo4jWarning.fromSummaryMetadata(metadata);

		assertThat(warnings).singleElement().satisfies(warning -> {
			assertThat(warning.getSQLState()).isNull();
			assertThat(((GqlStatusObject) warning).gqlStatus()).isNull();
			assertThat(((GqlStatusObject) warning).diagnosticRecord())
				.containsOnly(Map.entry("_severity", "INFORMATION"), Map.entry("_classification", "PERFORMANCE"));
		});
	}

	@Test
	void notificationsWithoutSeverityOrCategoryShouldHaveEmptyDiagnosticRecords() {
		var metadata = Map.of("notifications",
				bolt(List.of(notification("Neo.ClientNotification.Statement.UnknownLabelWarning", null, null))));

		var warnings = Neo4jWarning.fromSummaryMetadata(metadata);

		assertThat(warnings).singleElement().satisfies(warning -> {
			assertThat(warning.getSQLState()).isNull();
			assertThat(((GqlStatusObject) warning).diagnosticRecord()).isEmpty();
		});
	}

	@Test
	void notificationsShouldKeepTheirOrder() {
		var metadata = Map.of("notifications", bolt(List.of(notification("A", "WARNING", null),
				notification("B", "INFORMATION", null), notification("C", "WARNING", null))));

		assertThat(Neo4jWarning.fromSummaryMetadata(metadata)).extracting(SQLWarning::getMessage)
			.map(message -> message.split("[()]")[1])
			.containsExactly("A", "B", "C");
	}

	@Test
	void resultShouldBeImmutable() {
		var fromStatuses = Neo4jWarning.fromSummaryMetadata(statuses(status("01N50")));
		var fromNotifications = Neo4jWarning
			.fromSummaryMetadata(Map.of("notifications", bolt(List.of(notification("A", "WARNING", null)))));
		var empty = Neo4jWarning.fromSummaryMetadata(null);

		for (var warnings : List.of(fromStatuses, fromNotifications, empty)) {
			assertThatExceptionOfType(UnsupportedOperationException.class)
				.isThrownBy(() -> warnings.add(new SQLWarning()));
		}
	}

	@Test
	void diagnosticRecordShouldBeImmutable() {
		var warning = (GqlStatusObject) Neo4jWarning.fromSummaryMetadata(statuses(missingLabelStatus())).get(0);
		var diagnosticRecord = warning.diagnosticRecord();

		assertThatExceptionOfType(UnsupportedOperationException.class).isThrownBy(() -> diagnosticRecord.put("a", "b"));
		assertThat(warning.diagnosticRecord()).doesNotContainKey("a");
	}

	@Test
	void warningsShouldBeSerializable() throws IOException, ClassNotFoundException {
		var warning = Neo4jWarning.fromSummaryMetadata(statuses(missingLabelStatus())).get(0);

		var bytes = new ByteArrayOutputStream();
		try (var out = new ObjectOutputStream(bytes)) {
			out.writeObject(warning);
		}
		Object copy;
		try (var in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
			copy = in.readObject();
		}

		assertThat(copy).isInstanceOf(Neo4jWarning.class);
		var gqlStatusObject = (GqlStatusObject) copy;
		assertThat(((SQLWarning) copy).getMessage()).isEqualTo(MISSING_LABEL);
		assertThat(gqlStatusObject.gqlStatus()).isEqualTo("01N50");
		assertThat(gqlStatusObject.diagnosticRecord()).isEqualTo(((GqlStatusObject) warning).diagnosticRecord());
	}

}
