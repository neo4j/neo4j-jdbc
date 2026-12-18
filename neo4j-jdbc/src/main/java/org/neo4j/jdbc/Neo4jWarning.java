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

import java.io.Serial;
import java.sql.SQLWarning;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.neo4j.bolt.connection.values.Type;
import org.neo4j.bolt.connection.values.Value;
import org.neo4j.jdbc.values.Values;

/**
 * A {@link SQLWarning} created from the GQL-status objects (or the notifications on older
 * versions of the Bolt protocol) the server sends with the summary of a query. The
 * GQLSTATUS is used as SQLState.
 *
 * @author Michael J. Simons
 */
final class Neo4jWarning extends SQLWarning implements GqlStatusObject {

	@Serial
	private static final long serialVersionUID = -3196263452069431361L;

	/**
	 * SQLState for warnings from servers that only send notifications.
	 */
	private static final String GENERIC_WARNING = "01000";

	private final String gqlStatus;

	private final String statusDescription;

	private final HashMap<String, String> diagnosticRecord;

	private Neo4jWarning(String reason, String gqlStatus, String statusDescription,
			HashMap<String, String> diagnosticRecord) {
		super(reason, gqlStatus);
		this.gqlStatus = gqlStatus;
		this.statusDescription = statusDescription;
		this.diagnosticRecord = diagnosticRecord;
	}

	/**
	 * Extracts all warnings and informational statuses from the metadata of a result
	 * summary. Statuses signaling a successful completion or no data are ignored.
	 * @param metadata the metadata of a {@code PULL} or {@code DISCARD} summary
	 * @return a list of warnings, maybe empty, never {@literal null}
	 */
	static List<SQLWarning> fromSummaryMetadata(Map<String, Value> metadata) {
		if (metadata == null) {
			return List.of();
		}
		var statuses = metadata.get("statuses");
		if (isList(statuses)) {
			return fromStatuses(statuses);
		}
		var notifications = metadata.get("notifications");
		if (isList(notifications)) {
			return fromNotifications(notifications);
		}
		return List.of();
	}

	private static List<SQLWarning> fromStatuses(Value statuses) {
		var result = new ArrayList<SQLWarning>();
		for (var status : statuses.boltValues()) {
			var gqlStatus = string(status, "gql_status");
			if (gqlStatus == null || gqlStatus.startsWith("00") || gqlStatus.startsWith("02")) {
				continue;
			}
			var statusDescription = string(status, "status_description");
			result.add(new Neo4jWarning(statusDescription, gqlStatus, statusDescription,
					diagnosticRecord(status.getBoltValue("diagnostic_record"))));
		}
		return List.copyOf(result);
	}

	private static List<SQLWarning> fromNotifications(Value notifications) {
		var result = new ArrayList<SQLWarning>();
		for (var notification : notifications.boltValues()) {
			var description = string(notification, "description");
			var reason = "%s (%s): %s".formatted(string(notification, "title"), string(notification, "code"),
					description);
			var diagnosticRecord = new HashMap<String, String>();
			var severity = string(notification, "severity");
			if (severity != null) {
				diagnosticRecord.put("_severity", severity);
			}
			var category = string(notification, "category");
			if (category != null) {
				diagnosticRecord.put("_classification", category);
			}
			result.add(new Neo4jWarning(reason, "WARNING".equals(severity) ? GENERIC_WARNING : null, description,
					diagnosticRecord));
		}
		return List.copyOf(result);
	}

	private static boolean isList(Value value) {
		return value != null && value.boltValueType() == Type.LIST;
	}

	private static String string(Value map, String key) {
		if (!map.containsKey(key)) {
			return null;
		}
		var value = map.getBoltValue(key);
		return (value == null || value.isNull()) ? null : value.asString();
	}

	private static HashMap<String, String> diagnosticRecord(Value value) {
		var result = new HashMap<String, String>();
		if (value == null || value.isNull() || value.boltValueType() != Type.MAP) {
			return result;
		}
		for (var key : value.keys()) {
			var entry = Values.value(value.getBoltValue(key)).asObject();
			if (entry != null) {
				result.put(key, entry.toString());
			}
		}
		return result;
	}

	@Override
	public String gqlStatus() {
		return this.gqlStatus;
	}

	@Override
	public String statusDescription() {
		return this.statusDescription;
	}

	@Override
	public Map<String, String> diagnosticRecord() {
		return Map.copyOf(this.diagnosticRecord);
	}

	@Override
	public Optional<GqlStatusObject> cause() {
		return Optional.empty();
	}

}
