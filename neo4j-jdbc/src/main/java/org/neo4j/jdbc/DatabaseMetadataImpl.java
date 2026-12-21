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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.RowIdLifetime;
import java.sql.SQLException;
import java.sql.SQLTransientException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.neo4j.jdbc.Neo4jTransaction.PullResponse;
import org.neo4j.jdbc.Neo4jTransaction.ResultSummary;
import org.neo4j.jdbc.Neo4jTransaction.RunResponse;
import org.neo4j.jdbc.translator.spi.View;
import org.neo4j.jdbc.translator.spi.View.Column;
import org.neo4j.jdbc.values.AsValue;
import org.neo4j.jdbc.values.MapValue;
import org.neo4j.jdbc.values.Record;
import org.neo4j.jdbc.values.Type;
import org.neo4j.jdbc.values.Value;
import org.neo4j.jdbc.values.Values;

import static org.neo4j.jdbc.Neo4jExceptionParameters.withReason;

/**
 * Internal implementation for providing Neo4j specific database metadata.
 * <p>
 * PostgreSQL and SQL Standard way of defining Catalogs and Schema:
 *
 * <ul>
 * <li>A computer may have one cluster or multiple.</li>
 * <li>A database server is a cluster.</li>
 * <li>A cluster has catalogs. ( Catalog = Database )</li>
 * <li>Catalogs have schemas. (Schema = namespace of tables, and security boundary)</li>
 * <li>Schemas have tables</li>
 * <li>Tables have rows</li>
 * <li>Rows have values, defined by columns</li>
 * </ul>
 * From this excellent <a href="https://stackoverflow.com/a/17943883/1547989">answer</a>.
 *
 * @author Michael J. Simons
 * @author Conor Watson
 * @since 6.0.0
 */
final class DatabaseMetadataImpl implements Neo4jDatabaseMetaData {

	private static final Properties QUERIES;

	private static final String COL_TABLE_NAME = "TABLE_NAME";

	private static final String COL_TABLE_CAT = "TABLE_CAT";

	private static final String COL_TABLE_SCHEM = "TABLE_SCHEM";

	private static final String COL_COLUMN_NAME = "COLUMN_NAME";

	private static final String COL_GRANTOR = "GRANTOR";

	private static final String COL_GRANTEE = "GRANTEE";

	private static final String COL_PRIVILEGE = "PRIVILEGE";

	private static final String COL_IS_GRANTABLE = "IS_GRANTABLE";

	private static final String COL_SCOPE = "SCOPE";

	private static final String COL_DATA_TYPE = "DATA_TYPE";

	private static final String COL_TYPE_NAME = "TYPE_NAME";

	private static final String COL_COLUMN_SIZE = "COLUMN_SIZE";

	private static final String COL_BUFFER_LENGTH = "BUFFER_LENGTH";

	private static final String COL_DECIMAL_DIGITS = "DECIMAL_DIGITS";

	private static final String COL_PSEUDO_COLUMN = "PSEUDO_COLUMN";

	private static final String COL_TABLE_CATALOG = "TABLE_CATALOG";

	private static final String COL_KEY_SEQ = "KEY_SEQ";

	private static final String COL_PK_NAME = "PK_NAME";

	private static final String COL_PKTABLE_CAT = "PKTABLE_CAT";

	private static final String COL_PKTABLE_SCHEM = "PKTABLE_SCHEM";

	private static final String COL_PKTABLE_NAME = "PKTABLE_NAME";

	private static final String COL_PKCOLUMN_NAME = "PKCOLUMN_NAME";

	private static final String COL_FKTABLE_CAT = "FKTABLE_CAT";

	private static final String COL_FKTABLE_SCHEM = "FKTABLE_SCHEM";

	private static final String COL_FKTABLE_NAME = "FKTABLE_NAME";

	private static final String COL_FKCOLUMN_NAME = "FKCOLUMN_NAME";

	private static final String COL_UPDATE_RULE = "UPDATE_RULE";

	private static final String COL_DELETE_RULE = "DELETE_RULE";

	private static final String COL_FK_NAME = "FK_NAME";

	private static final String COL_DEFERRABILITY = "DEFERRABILITY";

	private static final String COL_PRECISION = "PRECISION";

	private static final String COL_LITERAL_PREFIX = "LITERAL_PREFIX";

	private static final String COL_LITERAL_SUFFIX = "LITERAL_SUFFIX";

	private static final String COL_CREATE_PARAMS = "CREATE_PARAMS";

	private static final String COL_AUTO_INCREMENT = "AUTO_INCREMENT";

	private static final String COL_SQL_DATETIME_SUB = "SQL_DATETIME_SUB";

	private static final String COL_FIXED_PREC_SCALE = "FIXED_PREC_SCALE";

	private static final String COL_UNSIGNED_ATTRIBUTE = "UNSIGNED_ATTRIBUTE";

	private static final String COL_MAXIMUM_SCALE = "MAXIMUM_SCALE";

	private static final String COL_SQL_DATA_TYPE = "SQL_DATA_TYPE";

	private static final String COL_NUM_PREC_RADIX = "NUM_PREC_RADIX";

	private static final String COL_LOCAL_TYPE_NAME = "LOCAL_TYPE_NAME";

	private static final String COL_NULLABLE = "NULLABLE";

	private static final String COL_CASE_SENSITIVE = "CASE_SENSITIVE";

	private static final String COL_MINIMUM_SCALE = "MINIMUM_SCALE";

	private static final String COL_SEARCHABLE = "SEARCHABLE";

	private static final String COL_TYPE_SCHEM = "TYPE_SCHEM";

	private static final String COL_TYPE_CAT = "TYPE_CAT";

	private static final String COL_SUPERTYPE_CAT = "SUPERTYPE_CAT";

	private static final String COL_SUPERTYPE_SCHEM = "SUPERTYPE_SCHEM";

	private static final String COL_SUPERTYPE_NAME = "SUPERTYPE_NAME";

	private static final String COL_SUPERTABLE_NAME = "SUPERTABLE_NAME";

	private static final String COL_ATTR_SIZE = "ATTR_SIZE";

	private static final String COL_SCOPE_SCHEMA = "SCOPE_SCHEMA";

	private static final String COL_SCOPE_TABLE = "SCOPE_TABLE";

	private static final String COL_CHAR_OCTET_LENGTH = "CHAR_OCTET_LENGTH";

	private static final String COL_SOURCE_DATA_TYPE = "SOURCE_DATA_TYPE";

	private static final String COL_ORDINAL_POSITION = "ORDINAL_POSITION";

	private static final String COL_IS_NULLABLE = "IS_NULLABLE";

	private static final String COL_REMARKS = "REMARKS";

	private static final String COL_ATTR_NAME = "ATTR_NAME";

	private static final String COL_ATTR_TYPE_NAME = "ATTR_TYPE_NAME";

	private static final String COL_SCOPE_CATALOG = "SCOPE_CATALOG";

	private static final String COL_ATTR_DEF = "ATTR_DEF";

	private static final String COL_COLUMN_USAGE = "COLUMN_USAGE";

	private static final String DEFAULT_SCHEMA = "public";

	private static final String TABLE_TYPE_RELATIONSHIP = "RELATIONSHIP";

	private static final String SEARCH_STRING_ESCAPE = "\\";

	private static final Pattern PATTERN_VALID_SQL_SEARCH_WILDCARDS = Pattern
		.compile("(?<!%s)[%%_]".formatted(SEARCH_STRING_ESCAPE.repeat(2)));

	private static final Pattern PATTERN_ESCAPED_SQL_SEARCH_WILDCARDS = Pattern
		.compile("%s([%%_])".formatted(SEARCH_STRING_ESCAPE.repeat(2)));

	static {
		QUERIES = new Properties();
		try {
			QUERIES.load(Objects.requireNonNull(
					DatabaseMetadataImpl.class.getResourceAsStream("/queries/DatabaseMetadata.properties")));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static final List<String> NUMERIC_FUNCTIONS = List.of("abs", "ceil", "floor", "isNaN", "rand", "round",
			"sign", "e", "exp", "log", "log10", "sqrt", "acos", "asin", "atan", "atan2", "cos", "cot", "degrees",
			"haversin", "pi", "radians", "sin", "tan");

	private static final List<String> STRING_FUNCTIONS = List.of("left", "ltrim", "replace", "reverse", "right",
			"rtrim", "split", "substring", "toLower", "toString", "toStringOrNull", "toUpper", "trim");

	private static final List<String> TIME_DATE_FUNCTIONS = List.of("date", "datetime", "localdatetime", "localtime",
			"time", "duration");

	private static final List<ClientInfoProperty> SUPPORTED_CLIENT_INFO_PROPERTIES = List.of(
			new ClientInfoProperty("ApplicationName", "The name of the application currently utilizing the connection"),
			new ClientInfoProperty("ClientUser",
					"The name of the user that the application using the connection is performing work for"),
			new ClientInfoProperty("ClientHostname",
					"The hostname of the computer the application using the connection is running on"));

	private static final Logger LOGGER = Logger.getLogger(DatabaseMetadataImpl.class.getCanonicalName());

	private final Connection connection;

	private final boolean automaticSqlTranslation;

	private final int relationshipSampleSize;

	private final Lazy<Boolean> apocAvailable;

	private final Lazy<Boolean> isVirtualGraph;

	private final Lazy<Map<VgTable, List<Column>>> virtualGraphSchema;

	private final Lazy<String> userName;

	private final Lazy<Boolean> readOnly;

	private final Map<GetTablesCacheKey, GetTablesCacheValue> tablesCache = new ConcurrentHashMap<>();

	private final Map<String, View> views;

	DatabaseMetadataImpl(Connection connection, boolean automaticSqlTranslation, int relationshipSampleSize,
			Collection<View> views) {
		this.connection = connection;
		this.automaticSqlTranslation = automaticSqlTranslation;
		this.relationshipSampleSize = relationshipSampleSize;

		this.apocAvailable = Lazy.of(this::isApocAvailable0);
		this.isVirtualGraph = Lazy.of(this::isVirtualGraph0);
		this.virtualGraphSchema = Lazy.of(this::getVirtualGraphSchema);
		// Those queries use administrative commands that do not compose with normal
		// queries, so we cache it here and hope for the best they don't interfere with
		// other queries.
		this.userName = Lazy.of(() -> {
			var response = doQueryForPullResponse(getRequest("getUserName"));
			return response.records().get(0).get(0).asString();
		});
		this.readOnly = Lazy.of(() -> {
			var response = doQueryForPullResponse(getRequest("isReadOnly", "name", this.getSingleCatalog()));
			return response.records().get(0).get(0).asBoolean();
		});
		this.views = views.stream().collect(Collectors.toMap(View::name, Function.identity(), (v1, v2) -> {
			throw new IllegalArgumentException("Duplicate name for Cypher-backed view " + v1);
		}, TreeMap::new));
	}

	boolean isApocAvailable() throws SQLException {
		return this.apocAvailable.resolveThrowing(SQLException.class);
	}

	boolean isVirtualGraph() throws SQLException {
		return this.isVirtualGraph.resolveThrowing(SQLException.class);
	}

	/**
	 * Checks whether APOC is available. A transient failure is rethrown, so that the
	 * result is not cached and the check is repeated on the next call.
	 * @return {@literal true} if APOC is available
	 * @throws SQLTransientException if the check failed in a way that might succeed when
	 * retried
	 */
	private boolean isApocAvailable0() throws SQLTransientException {
		try {
			var response = doQueryForPullResponse(new Request(
					"SHOW FUNCTIONS YIELD name WHERE name = 'apoc.version' RETURN count(*) >= 1 AS available",
					Map.of()));
			var records = response.records();
			return records.size() == 1 && records.get(0).get("available").asBoolean();
		}
		catch (SQLTransientException ex) {
			throw ex;
		}
		catch (SQLException ex) {
			return false;
		}
	}

	/**
	 * Checks whether the database is a virtual graph. A transient failure is rethrown, so
	 * that the result is not cached and the check is repeated on the next call.
	 * @return {@literal true} if the database is a virtual graph
	 * @throws SQLTransientException if the check failed in a way that might succeed when
	 * retried
	 */
	private boolean isVirtualGraph0() throws SQLTransientException {
		try {
			// At some point in some future, this will be a database information, but as
			// of May / June 2026,
			// its per DBMS.
			var response = doQueryForPullResponse(new Request("""
					CALL dbms.listCapabilities()
					YIELD name, value with name, value
					WHERE name = 'virtual_graph.enabled'
					RETURN value AS enabled""", Map.of()));
			var records = response.records();
			return records.size() == 1 && records.get(0).get("enabled").asBoolean();
		}
		catch (SQLTransientException ex) {
			throw ex;
		}
		catch (SQLException ex) {
			return false;
		}
	}

	static Request getRequest(String queryName, Object... keyAndValues) {
		Map<String, Object> args = new HashMap<>();

		// Yolo in all ways possible, internally called only anyway
		for (int i = 0; i < keyAndValues.length; i += 2) {
			args.put((String) keyAndValues[i], keyAndValues[i + 1]);
		}
		return new Request(QUERIES.getProperty(queryName), args);
	}

	@Override
	public boolean allProceduresAreCallable() throws SQLException {
		var response = doQueryForPullResponse(getRequest("allProceduresAreCallable"));

		List<String> executableProcedures = new ArrayList<>();
		for (Record record : response.records()) {
			executableProcedures.add(record.get(0).asString());
		}
		if (executableProcedures.isEmpty()) {
			return false;
		}

		try (var proceduresResultSet = getProcedures(null, null, null)) {
			while (proceduresResultSet.next()) {
				if (!executableProcedures.contains(proceduresResultSet.getString(3))) {
					return false;
				}
			}
		}

		return true;
	}

	@Override
	public boolean allTablesAreSelectable() {
		return true;
	}

	@Override
	public String getURL() throws SQLException {
		return this.connection.unwrap(Neo4jConnection.class).getDatabaseURL().toString();
	}

	@Override
	public String getUserName() throws SQLException {
		return this.userName.resolveThrowing(SQLException.class);
	}

	@Override
	public boolean isReadOnly() throws SQLException {
		return this.readOnly.resolveThrowing(SQLException.class)
				|| this.isVirtualGraph.resolveThrowing(SQLException.class);
	}

	// Wrt ordering see
	// https://neo4j.com/docs/cypher-manual/current/clauses/order-by/#order-null
	@Override
	public boolean nullsAreSortedHigh() {
		return true;
	}

	@Override
	public boolean nullsAreSortedLow() {
		return false;
	}

	@Override
	public boolean nullsAreSortedAtStart() {
		return false;
	}

	@Override
	public boolean nullsAreSortedAtEnd() {
		return true;
	}

	@Override
	public String getDatabaseProductName() throws SQLException {
		var response = doQueryForPullResponse(getRequest("getDatabaseProductName"));

		var record = response.records().get(0);
		return "%s-%s-%s".formatted(record.get(0).asString(), record.get(1).asString(), record.get(2).asString());
	}

	@Override
	public String getDatabaseProductVersion() throws SQLException {
		var response = doQueryForPullResponse(getRequest("getDatabaseProductVersion"));

		return response.records().get(0).get(0).asString();
	}

	@Override
	public String getDriverName() {
		return "Neo4j JDBC Driver";
	}

	@Override
	public String getDriverVersion() {
		return ProductVersion.getValue();
	}

	@Override
	public int getDriverMajorVersion() {
		return ProductVersion.getMajorVersion();
	}

	@Override
	public int getDriverMinorVersion() {
		return ProductVersion.getMinorVersion();
	}

	@Override
	public boolean usesLocalFiles() {
		return false;
	}

	@Override
	public boolean usesLocalFilePerTable() {
		return false;
	}

	// Identifiers are actually all case-sensitive in neo4j (apart from build in
	// procedures), i.e.
	// WITH 1 AS foobar WITH FooBar AS bazbar RETURN bazbar
	// will fail with Variable `FooBar` not defined, which also applies to result.
	// From
	// WITH 1 AS FooBar RETURN FooBar AS foobar, FooBar
	// you can request both foobar and FooBar
	@Override
	public boolean supportsMixedCaseIdentifiers() {
		return true;
	}

	@Override
	public boolean storesUpperCaseIdentifiers() {
		return false;
	}

	@Override
	public boolean storesLowerCaseIdentifiers() {
		return false;
	}

	@Override
	public boolean storesMixedCaseIdentifiers() {
		return true;
	}

	@Override
	public boolean supportsMixedCaseQuotedIdentifiers() {
		return true;
	}

	@Override
	public boolean storesUpperCaseQuotedIdentifiers() {
		return false;
	}

	@Override
	public boolean storesLowerCaseQuotedIdentifiers() {
		return false;
	}

	@Override
	public boolean storesMixedCaseQuotedIdentifiers() {
		return true;
	}

	@Override
	public String getIdentifierQuoteString() {
		return "`";
	}

	@Override
	public String getSQLKeywords() {
		return "";
	}

	@Override
	public String getNumericFunctions() {
		return String.join(",", NUMERIC_FUNCTIONS);
	}

	@Override
	public String getStringFunctions() {
		return String.join(",", STRING_FUNCTIONS);
	}

	@Override
	public String getSystemFunctions() throws SQLException {
		var functions = new ArrayList<String>();
		try (var rs = getFunctions(null, null, null)) {
			while (rs.next()) {
				functions.add(rs.getString("FUNCTION_NAME"));
			}
		}
		return String.join(",", functions);
	}

	@Override
	public String getTimeDateFunctions() {
		return String.join(",", TIME_DATE_FUNCTIONS);
	}

	@Override
	public String getSearchStringEscape() {
		return SEARCH_STRING_ESCAPE;
	}

	@Override
	public String getExtraNameCharacters() {
		return "";
	}

	@Override
	public boolean supportsAlterTableWithAddColumn() {
		return false;
	}

	@Override
	public boolean supportsAlterTableWithDropColumn() {
		return false;
	}

	@Override
	public boolean supportsColumnAliasing() {
		return true;
	}

	@Override
	public boolean nullPlusNonNullIsNull() {
		return true;
	}

	@Override
	public boolean supportsConvert() {
		LOGGER.log(Level.FINE, "supportsConvert returns false for now, that might change in the future.");
		return false;
	}

	@Override
	public boolean supportsConvert(int fromType, int toType) {
		LOGGER.log(Level.FINE, "supportsConvert returns false for now, that might change in the future.");
		return false;
	}

	@Override
	public boolean supportsTableCorrelationNames() {
		return this.automaticSqlTranslation;
	}

	// This method is supposed to return `false` when table correlations names are
	// restricted to being different
	// from the referenced table.
	@Override
	public boolean supportsDifferentTableCorrelationNames() {
		return false;
	}

	@Override
	public boolean supportsExpressionsInOrderBy() {
		return true;
	}

	@Override
	public boolean supportsOrderByUnrelated() {
		return true;
	}

	@Override
	public boolean supportsGroupBy() {
		return true;
	}

	@Override
	public boolean supportsGroupByUnrelated() {
		return true;
	}

	@Override
	public boolean supportsGroupByBeyondSelect() {
		return true;
	}

	@Override
	public boolean supportsLikeEscapeClause() {
		return false;
	}

	@Override
	public boolean supportsMultipleResultSets() {
		return false;
	}

	@Override
	public boolean supportsMultipleTransactions() {
		return true;
	}

	@Override
	public boolean supportsNonNullableColumns() {
		return true;
	}

	@Override
	public boolean supportsMinimumSQLGrammar() {
		return this.automaticSqlTranslation;
	}

	@Override
	public boolean supportsCoreSQLGrammar() {
		return this.automaticSqlTranslation;
	}

	@Override
	public boolean supportsExtendedSQLGrammar() {
		if (this.automaticSqlTranslation) {
			LOGGER.log(Level.FINE,
					"supportsExtendedSQLGrammar returns false for now despite automatic sql translation being on, that might change in the future.");
		}
		return false;
	}

	@Override
	public boolean supportsANSI92EntryLevelSQL() {
		return this.automaticSqlTranslation;
	}

	@Override
	public boolean supportsANSI92IntermediateSQL() {
		if (this.automaticSqlTranslation) {
			LOGGER.log(Level.FINE,
					"supportsANSI92IntermediateSQL returns false for now despite automatic sql translation being on, that might change in the future.");
		}
		return false;
	}

	@Override
	public boolean supportsANSI92FullSQL() {
		if (this.automaticSqlTranslation) {
			LOGGER.log(Level.FINE,
					"supportsANSI92FullSQL returns false for now despite automatic sql translation being on, that might change in the future.");
		}
		return false;
	}

	@Override
	public boolean supportsIntegrityEnhancementFacility() {
		return false;
	}

	@Override
	public boolean supportsOuterJoins() {
		return this.automaticSqlTranslation;
	}

	@Override
	public boolean supportsFullOuterJoins() {
		return this.automaticSqlTranslation;
	}

	@Override
	public boolean supportsLimitedOuterJoins() {
		return false;
	}

	@Override
	public String getSchemaTerm() {
		return "schema";
	}

	@Override
	public String getProcedureTerm() {
		return "procedure";
	}

	@Override
	public String getCatalogTerm() {
		return "database";
	}

	@Override
	public boolean isCatalogAtStart() {
		return true;
	}

	@Override
	public String getCatalogSeparator() {
		return ".";
	}

	@Override
	public boolean supportsSchemasInDataManipulation() {
		return false;
	}

	@Override
	public boolean supportsSchemasInProcedureCalls() {
		return false;
	}

	@Override
	public boolean supportsSchemasInTableDefinitions() {
		return false;
	}

	@Override
	public boolean supportsSchemasInIndexDefinitions() {
		return false;
	}

	@Override
	public boolean supportsSchemasInPrivilegeDefinitions() {
		return false;
	}

	@Override
	public boolean supportsCatalogsInDataManipulation() {
		return false;
	}

	@Override
	public boolean supportsCatalogsInProcedureCalls() {
		return false;
	}

	@Override
	public boolean supportsCatalogsInTableDefinitions() {
		return false;
	}

	@Override
	public boolean supportsCatalogsInIndexDefinitions() {
		return false;
	}

	@Override
	public boolean supportsCatalogsInPrivilegeDefinitions() {
		return false;
	}

	@Override
	public boolean supportsPositionedDelete() {
		return false;
	}

	@Override
	public boolean supportsPositionedUpdate() {
		return false;
	}

	@Override
	public boolean supportsSelectForUpdate() {
		return false;
	}

	@Override
	public boolean supportsStoredProcedures() {
		return true;
	}

	@Override
	public boolean supportsSubqueriesInComparisons() {
		return false;
	}

	@Override
	public boolean supportsSubqueriesInExists() {
		return true;
	}

	@Override
	public boolean supportsSubqueriesInIns() {
		return true;
	}

	@Override
	public boolean supportsSubqueriesInQuantifieds() {
		return false;
	}

	@Override
	public boolean supportsCorrelatedSubqueries() {
		return false;
	}

	@Override
	public boolean supportsUnion() {
		return true;
	}

	@Override
	public boolean supportsUnionAll() {
		return true;
	}

	@Override
	public boolean supportsOpenCursorsAcrossCommit() {
		return false;
	}

	@Override
	public boolean supportsOpenCursorsAcrossRollback() {
		return false;
	}

	@Override
	public boolean supportsOpenStatementsAcrossCommit() {
		return false;
	}

	@Override
	public boolean supportsOpenStatementsAcrossRollback() {
		return false;
	}

	@Override
	public int getMaxBinaryLiteralLength() {
		return 0; // No limit or unknown
	}

	@Override
	public int getMaxCharLiteralLength() {
		return 0;
	}

	@Override
	public int getMaxColumnNameLength() {
		return 0;
	}

	@Override
	public int getMaxColumnsInGroupBy() {
		return 0;
	}

	@Override
	public int getMaxColumnsInIndex() {
		return 0;
	}

	@Override
	public int getMaxColumnsInOrderBy() {
		return 0;
	}

	@Override
	public int getMaxColumnsInSelect() {
		return 0;
	}

	@Override
	public int getMaxColumnsInTable() {
		return 0;
	}

	@Override
	public int getMaxConnections() throws SQLException {
		var response = doQueryForPullResponse(getRequest("getMaxConnections"));

		if (response.records().isEmpty()) {
			return 0;
		}
		var record = response.records().get(0);
		return record.get(0).asInt();
	}

	@Override
	public int getMaxCursorNameLength() {
		return 0;
	}

	@Override
	public int getMaxIndexLength() {
		return 0;
	}

	@Override
	public int getMaxSchemaNameLength() {
		return 0;
	}

	@Override
	public int getMaxProcedureNameLength() {
		return 0;
	}

	@Override
	public int getMaxCatalogNameLength() {
		return 63;
	}

	@Override
	public int getMaxRowSize() {
		return 0;
	}

	@Override
	public boolean doesMaxRowSizeIncludeBlobs() {
		return true;
	}

	@Override
	public int getMaxStatementLength() {
		return 0;
	}

	@Override
	public int getMaxStatements() {
		return 0;
	}

	@Override
	public int getMaxTableNameLength() {
		return 0;
	}

	@Override
	public int getMaxTablesInSelect() {
		return 0;
	}

	@Override
	public int getMaxUserNameLength() {
		// At least that's the max length for other names
		// https://neo4j.com/docs/cypher-manual/current/syntax/naming
		return 65535;
	}

	@Override
	public int getDefaultTransactionIsolation() {
		return Connection.TRANSACTION_READ_COMMITTED;
	}

	@Override
	public boolean supportsTransactions() {
		return true;
	}

	@Override
	public boolean supportsTransactionIsolationLevel(int level) {
		return level == Connection.TRANSACTION_NONE || level == Connection.TRANSACTION_READ_COMMITTED;
	}

	@Override
	public boolean supportsDataDefinitionAndDataManipulationTransactions() {
		return true;
	}

	@Override
	public boolean supportsDataManipulationTransactionsOnly() {
		return false;
	}

	@Override
	public boolean dataDefinitionCausesTransactionCommit() {
		return false;
	}

	@Override
	public boolean dataDefinitionIgnoredInTransactions() {
		return false;
	}

	/**
	 * In order to honor the three reserved columns in the return from getProcedures as
	 * outlined in the docs for jdbc we have used reserved_1 reserved_2 reserved_3 these
	 * should not be used.
	 * @param catalog should always be null as does not apply to Neo4j.
	 * @param schemaPattern should always be null as does not apply to Neo4j.
	 * @param procedureNamePattern a procedure name pattern; must match the procedure name
	 * as it is stored in the database
	 * @return a {@link ResultSet} that contains the procedures that you can execute with
	 * the columns: name, description, mode and worksOnSystem.
	 * @throws SQLException if you try and call with catalog or schema
	 */
	@Override
	public ResultSet getProcedures(String catalog, String schemaPattern, String procedureNamePattern)
			throws SQLException {

		assertSchemaIsPublicOrNull(schemaPattern);
		var targetCatalog = resolveCatalog(catalog);

		var request = getRequest("getProcedures", "name", procedureNamePattern, "procedureType",
				DatabaseMetaData.procedureResultUnknown, "catalogAsParameterWorkaround", targetCatalog);
		return doQueryForResultSet(request, targetCatalog);
	}

	@Override
	public ResultSet getProcedureColumns(String catalog, String schemaPattern, String procedureNamePattern,
			String columnNamePattern) throws SQLException {

		assertSchemaIsPublicOrNull(schemaPattern);
		var targetCatalog = resolveCatalog(catalog);

		var intermediateResults = getArgumentDescriptions("PROCEDURES", procedureNamePattern, targetCatalog);

		var request = getRequest("getProcedureColumns", "results", intermediateResults, "columnNamePattern",
				columnNamePattern, "columnType", DatabaseMetaData.procedureColumnIn, "nullable",
				DatabaseMetaData.procedureNullableUnknown, "catalogAsParameterWorkaround", targetCatalog, "returnType",
				DatabaseMetaData.procedureColumnResult);
		return doQueryForResultSet(request, targetCatalog);
	}

	@Override
	public ResultSet getTables(String catalog, String schemaPattern, String tableNamePattern, String[] types)
			throws SQLException {

		assertSchemaIsPublicOrNull(schemaPattern);
		return getTablesOfCatalog(resolveCatalog(catalog), schemaPattern, tableNamePattern, types);
	}

	/**
	 * Retrieves the tables of an already resolved catalog.
	 * @param targetCatalog the result of {@link #resolveCatalog(String)}
	 * @param schemaPattern the schema pattern
	 * @param tableNamePattern the table name pattern
	 * @param types the table types
	 * @return the tables
	 * @throws SQLException if retrieving the tables fails
	 */
	private ResultSet getTablesOfCatalog(String targetCatalog, String schemaPattern, String tableNamePattern,
			String[] types) throws SQLException {
		try {
			var key = new GetTablesCacheKey(targetCatalog, schemaPattern, tableNamePattern, types);
			var result = this.tablesCache.computeIfAbsent(key, this::getTables0);
			// We cannot cache the result set, as any proper usage would close it for
			// good, and it's much harder to dig down into the implementation and prevent
			// closing it on a case base case basis than just recreating it
			return new LocalStatementImpl(this.connection, result.runResponse, result.pullResponse).getResultSet();
		}
		catch (UncheckedSQLException ex) {
			throw ex.getCause();
		}
	}

	private Map<VgTable, List<Column>> getVirtualGraphSchema() throws SQLException {

		if (!isVirtualGraph()) {
			return Map.of();
		}

		// `db.info()` is not supported, so the current catalog is used
		var tableCat = getSingleCatalog();
		var tableSchem = DEFAULT_SCHEMA;
		var tables = new TreeMap<VgTable, List<Column>>((o1, o2) -> {
			var result = -1 * o1.TABLE_TYPE.compareTo(o2.TABLE_TYPE());
			if (result == 0) {
				return o1.TABLE_NAME.compareTo(o2.TABLE_NAME);
			}
			return result;
		});

		try (var result = doQueryForResultSet(
				new Request("CALL apoc.meta.schema() YIELD value RETURN value", Map.of()))) {
			result.next();
			var schema = result.getObject("value", MapValue.class);
			for (var key : schema.keys()) {
				var entity = schema.get(key);

				if ("node".equals(entity.get("type").asString())) {
					var relationships = entity.get("relationships");
					for (var type : relationships.keys()) {
						var relationship = relationships.get(type);
						if ("in".equals(relationship.get("direction").asString())) {
							continue;
						}
						// The OS specific new lines are on purpose
						@SuppressWarnings({ "squid:S3457" })
						var remark = "%s\n%s\n%s".formatted(key, type,
								relationship.get("labels").asList(Value::asString).get(0));
						tables.put(
								new VgTable(tableCat, tableSchem,
										"%s_%s_%s".formatted(key, type,
												relationship.get("labels").asList(Value::asString).get(0)),
										TABLE_TYPE_RELATIONSHIP, remark, null, null, null, null),
								vgProperties(relationship));
					}

					tables.put(new VgTable(tableCat, tableSchem, key, "TABLE", null, null, null, null, null),
							vgProperties(entity));
				}
			}
		}

		this.views.forEach((key, value) -> tables
			.put(new VgTable(tableCat, tableSchem, key, "CBV", null, null, null, null, null), value.columns()));

		return Collections.unmodifiableSortedMap(tables);
	}

	private List<Record> getVirtualGraphColumns(FormattedSearchPattern tableNamePattern,
			FormattedSearchPattern columnNamePattern) throws SQLException {

		if (!isVirtualGraph()) {
			return List.of();
		}

		var keys = List.of("tables", "propertyName", "propertyTypes", "TABLE_TYPE", "relationshipType",
				COL_SCOPE_TABLE);
		var vgSchema = this.virtualGraphSchema.resolve();
		var selected = vgSchema.entrySet()
			.stream()
			.filter(table -> tableNamePattern.matches(table.getKey().TABLE_NAME) && (columnNamePattern.isNull()
					|| table.getValue().stream().anyMatch(column -> columnNamePattern.matches(column.name()))))
			.map(table -> Map.entry(table.getKey(),
					table.getValue().stream().filter(column -> columnNamePattern.matches(column.name())).toList()))
			.toList();

		var records = new ArrayList<Record>();

		var isRelationship = (Predicate<Map.Entry<VgTable, List<Column>>>) entry -> entry.getKey().TABLE_TYPE
			.equals(TABLE_TYPE_RELATIONSHIP);
		selected.stream().filter(Predicate.not(isRelationship)).forEach(entry -> {
			for (var columns : entry.getValue()) {
				var row = toValues(entry, columns, Values.NULL, Values.NULL);
				records.add(Record.of(keys, row));
			}
		});

		selected.stream().filter(isRelationship).forEach(relationship -> {

			// This is always safe with RELATIONSHIP tables
			var remarks = relationship.getKey().REMARKS.split("\n");
			for (var columns : relationship.getValue()) {
				var row = toValues(relationship, columns, Values.value(remarks[1]), Values.NULL);
				records.add(Record.of(keys, row));
			}

			var start = vgSchema.entrySet()
				.stream()
				.filter(node -> node.getKey().TABLE_NAME.equals(remarks[0]))
				.findFirst()
				.orElseThrow();
			var end = vgSchema.entrySet()
				.stream()
				.filter(node -> node.getKey().TABLE_NAME.equals(remarks[2]))
				.findFirst()
				.orElseThrow();

			for (var node : List.of(start, end)) {
				for (var columns : node.getValue()) {
					var row = toValues(relationship, columns, Values.value(remarks[1]),
							Values.value(node.getKey().TABLE_NAME));
					records.add(Record.of(keys, row));
				}
			}
		});

		return records;
	}

	private static Value[] toValues(Map.Entry<VgTable, List<Column>> entry, Column columns, Value relationshipType,
			Value scopeTable) {
		return new Value[] { Values.value(List.of(entry.getKey().TABLE_NAME)), Values.value(columns.name()),
				Values.value(List.of(columns.type())), Values.value(entry.getKey().TABLE_TYPE), relationshipType,
				scopeTable };
	}

	private static List<Column> vgProperties(Value entity) {
		var result = new ArrayList<Column>();
		var properties = entity.get("properties");
		for (var property : properties.keys()) {
			result.add(new Column(property, property, properties.get(property).get("type").asString()));
		}
		return List.copyOf(result);
	}

	private GetTablesCacheValue getTables0(GetTablesCacheKey key) {

		var tableNamePattern = FormattedSearchPattern.of(key.tableNamePattern);
		var types = key.types();

		try {
			if (isVirtualGraph()) {
				var vgSchema = this.virtualGraphSchema.resolve();
				var selected = vgSchema.keySet()
					.stream()
					.filter(table -> tableNamePattern.matches(table.TABLE_NAME)
							&& (types == null || Arrays.stream(types).anyMatch(type -> type.equals(table.TABLE_TYPE))))
					.toList();
				return GetTablesCacheValue.of(selected);
			}

			// Cypher-backed views are defined for the current catalog only
			var viewNames = isCurrentCatalog(key.catalog()) ? this.views.keySet() : Set.<String>of();
			var request = getRequest(isApocAvailable() ? "getTablesApoc" : "getTablesFallback", "name",
					tableNamePattern, "sampleSize", this.relationshipSampleSize, "types", types, "views", viewNames);

			try (var resultSet = doQueryForResultSet(request, key.catalog())) {
				return GetTablesCacheValue.of(resultSet);
			}
		}
		catch (SQLException ex) {
			throw new UncheckedSQLException(ex);
		}
	}

	@Override
	public ResultSet getCatalogs() throws SQLException {

		return doQueryForResultSet(getRequest("getCatalogs"));
	}

	@Override
	public ResultSet getTableTypes() throws SQLException {
		var keys = new ArrayList<String>();
		keys.add("TABLE_TYPE");

		var runResponse = createRunResponseForStaticKeys(keys);
		var pullResponse = staticPullResponseFor(keys, List.of(new Value[] { Values.value("TABLE") },
				new Value[] { Values.value(TABLE_TYPE_RELATIONSHIP) }, new Value[] { Values.value("CBV") }));
		return new LocalStatementImpl(this.connection, runResponse, pullResponse).getResultSet();
	}

	static Value getMaxPrecision(int type) {
		if (type == Types.BIGINT) {
			// 64bit;
			return Values.value(19);
		}
		if (type == Types.INTEGER) {
			return Values.value(10);
		}
		if (type == Types.DOUBLE) {
			// 64bit double,
			// https://stackoverflow.com/questions/322749/retain-precision-with-double-in-java
			// Neo4j has no fixed point arithmetic, so it's kinda guess work.
			return Values.value(15);
		}
		return Values.NULL;
	}

	private Stream<Map<String, String>> getViewColumns() {
		return this.views.values()
			.stream()
			.flatMap(view -> view.columns()
				.stream()
				.map(column -> Map.of("viewName", view.name(), "propertyName", column.name(), "propertyType",
						column.type())));
	}

	// Yep, this is complex; S3047 is about looping the records twice
	// which is needed, however.
	@SuppressWarnings({ "squid:S3776", "squid:S3047" })
	@Override
	public ResultSet getColumns(String catalog, String schemaPattern, String tableNamePattern, String columnNamePattern)
			throws SQLException {

		assertSchemaIsPublicOrNull(schemaPattern);
		var targetCatalog = resolveCatalog(catalog);

		var formattedTableNamePattern = FormattedSearchPattern.of(tableNamePattern);
		var formattedColumnNamePattern = FormattedSearchPattern.of(columnNamePattern);
		List<Record> records;
		if (isVirtualGraph()) {
			records = getVirtualGraphColumns(formattedTableNamePattern, formattedColumnNamePattern);
		}
		else {
			// Cypher-backed views are defined for the current catalog only
			var viewColumns = isCurrentCatalog(targetCatalog) ? getViewColumns().toList() : List.of();
			var request = getRequest("getColumns", "name", formattedTableNamePattern, "column_name",
					formattedColumnNamePattern, "sampleSize", this.relationshipSampleSize, "viewColumns", viewColumns);
			var innerColumnsResponse = doQueryForPullResponse(request, targetCatalog);

			records = innerColumnsResponse.records()
				.stream()
				.filter(record -> !(record.get(1).isNull() || record.get(2).isNull()))
				.toList();
		}

		var rows = new LinkedList<Value[]>();

		var columnPerLabel = new HashMap<Value, Set<Value>>();

		var cbvs = new HashSet<Value>();

		// Distribution of property names, needed upfront
		var propertyCount = new HashMap<Value, AtomicInteger>();
		for (var record : records) {

			var propertyName = record.get(1);
			propertyCount.computeIfAbsent(propertyName, ignored -> new AtomicInteger()).incrementAndGet();
		}

		for (var record : records) {

			var propertyName = record.get(1);
			var propertyTypes = record.get(2);

			var nodeLabels = record.get(0);
			Value labelsOrTypes = nodeLabels;
			var tableType = record.get("TABLE_TYPE").asString();
			if (TABLE_TYPE_RELATIONSHIP.equals(tableType)) {
				// This column contains the flat rel type, so that we don't have to strip
				// away start / end node again.
				labelsOrTypes = Values.value(List.of(record.get("relationshipType").asString()));
			}
			var propertyTypeList = propertyTypes.asList(propertyType -> propertyType);
			var propertyType = getTypeFromList(propertyTypeList, propertyName.asString());

			var NULLABLE = DatabaseMetaData.columnNullable;
			var IS_NULLABLE = "YES";
			var innerRequest = getRequest("getColumns.nullability", "nodeLabels", labelsOrTypes, "propertyName",
					propertyName);
			try (var result = doQueryForResultSet(innerRequest, targetCatalog)) {
				result.next();
				if (result.getBoolean(1)) {
					NULLABLE = DatabaseMetaData.columnNoNulls;
					IS_NULLABLE = "NO";
				}
			}

			var scopeTable = record.get(COL_SCOPE_TABLE);
			var nodeLabelList = nodeLabels.asList(Function.identity());
			for (Value nodeLabel : nodeLabelList) {
				// Avoid duplicates while unrolling
				var properties = columnPerLabel.computeIfAbsent(nodeLabel, i -> new HashSet<>());
				if (properties.contains(propertyName)) {
					continue;
				}
				if (propertyCount.get(propertyName).getPlain() > 1 && !scopeTable.isNull()) {
					propertyName = Values
						.value(scopeTable.asString().toLowerCase(Locale.ROOT) + "_" + propertyName.asString());
				}
				properties.add(propertyName);
				var values = addColumn(targetCatalog, nodeLabel, propertyName, propertyType, NULLABLE, IS_NULLABLE,
						nodeLabelList.indexOf(nodeLabel) + 1, false, scopeTable);
				rows.add(values.toArray(Value[]::new));
				if ("CBV".equals(tableType)) {
					cbvs.add(nodeLabel);
				}
			}
		}

		if (columnPerLabel.isEmpty()) {
			var tables = getTablesOfCatalog(targetCatalog, schemaPattern, tableNamePattern, null);
			while (tables.next()) {
				columnPerLabel.put(tables.getObject(COL_TABLE_NAME, Value.class), new HashSet<>());
			}
		}

		// Add artificial element ids, except for Cypher-backed views
		for (Value v : columnPerLabel.keySet()) {
			if (cbvs.contains(v)) {
				continue;
			}
			boolean isRelationship = v.asString().contains("_");
			var additionalIds = new ArrayList<>(List.of("v$id"));
			if (isRelationship) {
				var result = getTablesOfCatalog(targetCatalog, null, v.asString(),
						new String[] { TABLE_TYPE_RELATIONSHIP });
				if (result.next()) {
					var definition = result.getString(COL_REMARKS).split("\n");
					additionalIds.add("v$" + definition[0].toLowerCase(Locale.ROOT) + "_id");
					additionalIds.add("v$" + definition[2].toLowerCase(Locale.ROOT) + "_id");
				}
			}
			for (var additionalId : additionalIds) {
				if (!formattedColumnNamePattern.matches(additionalId)) {
					continue;
				}

				var values = addColumn(targetCatalog, v, Values.value(additionalId), Values.value("String"),
						DatabaseMetaData.columnNoNulls, "NO", 0, true, Values.NULL);
				rows.add(0, values.toArray(Value[]::new));
			}
		}

		var keys = getKeysForGetColumns();
		var runResponse = createRunResponseForStaticKeys(keys);
		var pullResponse = staticPullResponseFor(keys, rows);

		return new LocalStatementImpl(this.connection, runResponse, pullResponse).getResultSet();
	}

	private static ArrayList<Value> addColumn(String catalog, Value nodeLabel, Value propertyName, Value propertyType,
			int NULLABLE, String IS_NULLABLE, Integer ordinalPosition, boolean generated, Value scopeTable) {
		var values = new ArrayList<Value>();
		values.add(Values.value(catalog)); // TABLE_CAT
		values.add(Values.value(DEFAULT_SCHEMA)); // TABLE_SCHEM is always public
		values.add(nodeLabel); // TABLE_NAME
		values.add(propertyName); // COLUMN_NAME
		var columnType = Neo4jConversions.toSqlTypeFromOldCypherType(propertyType.asString());
		values.add(Values.value(columnType)); // DATA_TYPE
		values.add(Values.value(Neo4jConversions.oldCypherTypesToNew(propertyType.asString()))); // TYPE_NAME
		values.add(getMaxPrecision(columnType)); // COLUMN_SIZE
		values.add(Values.NULL); // BUFFER_LENGTH
		values.add(Values.NULL); // DECIMAL_DIGITS
		values.add(Values.value(2)); // NUM_PREC_RADIX
		values.add(Values.value(NULLABLE));
		values.add(Values.NULL); // REMARKS
		values.add(Values.NULL); // COLUMN_DEF
		values.add(Values.NULL); // SQL_DATA_TYPE - unused
		values.add(Values.NULL); // SQL_DATETIME_SUB
		values.add(Values.NULL); // CHAR_OCTET_LENGTH
		values.add(Values.value(ordinalPosition)); // ORDINAL_POSITION
		values.add(Values.value(IS_NULLABLE));
		values.add(Values.NULL); // SCOPE_CATALOG
		values.add(Values.NULL); // SCOPE_SCHEMA
		values.add(scopeTable); // SCOPE_TABLE
		values.add(Values.NULL); // SOURCE_DATA_TYPE
		values.add(Values.value("NO")); // IS_AUTOINCREMENT
		values.add(Values.value(generated ? "YES" : "NO")); // IS_GENERATEDCOLUMN
		return values;
	}

	static PullResponse staticPullResponseFor(List<String> keys, List<Value[]> rows) {
		return new PullResponse() {
			@Override
			public List<Record> records() {
				var records = new ArrayList<Record>(rows.size());

				for (Value[] values : rows) {
					records.add(Record.of(keys, values));
				}

				return records;
			}

			@Override
			public Optional<ResultSummary> resultSummary() {
				return Optional.empty(); // might need to populate this at some point.
			}

			@Override
			public boolean hasMore() {
				return false;
			}
		};
	}

	static ResultSet resultSetForParameters(Connection connection, Map<String, Object> parameters) throws SQLException {
		List<String> keys = new ArrayList<>();
		Value[] columns = new Value[parameters.size()];
		int i = 0;
		for (Map.Entry<String, Object> entry : parameters.entrySet()) {
			String k = entry.getKey();
			Object v = entry.getValue();
			keys.add(k);
			columns[i++] = (v instanceof Value value) ? value : Values.value(v);
		}
		var runResponse = createRunResponseForStaticKeys(keys);
		var pullResponse = DatabaseMetadataImpl.staticPullResponseFor(keys, List.<Value[]>of(columns));
		return new LocalStatementImpl(connection, runResponse, pullResponse).getResultSet();
	}

	private static Value getTypeFromList(List<Value> types, String propertyName) {
		if (types.size() > 1) {
			LOGGER.log(Level.FINE,
					"More than one property type found for property {0}, api will still return first one found.",
					propertyName);

			for (var propertyType : types) {
				if (propertyType.asString().toUpperCase(Locale.ROOT).startsWith("STRING")) {
					return propertyType;
				}
			}

			return Values.value("Any");
		}

		return types.get(0);
	}

	private static List<String> getKeysForGetColumns() {
		var keys = new ArrayList<String>();
		keys.add(COL_TABLE_CAT);
		keys.add(COL_TABLE_SCHEM);
		keys.add(COL_TABLE_NAME);
		keys.add(COL_COLUMN_NAME);
		keys.add(COL_DATA_TYPE);
		keys.add(COL_TYPE_NAME); // this will be computed if possible.
		keys.add(COL_COLUMN_SIZE);
		keys.add(COL_BUFFER_LENGTH);
		keys.add(COL_DECIMAL_DIGITS);
		keys.add(COL_NUM_PREC_RADIX);
		keys.add(COL_NULLABLE);
		keys.add(COL_REMARKS);
		keys.add("COLUMN_DEF");
		keys.add(COL_SQL_DATA_TYPE);
		keys.add(COL_SQL_DATETIME_SUB);
		keys.add(COL_CHAR_OCTET_LENGTH);
		keys.add(COL_ORDINAL_POSITION);
		keys.add(COL_IS_NULLABLE);
		keys.add(COL_SCOPE_CATALOG);
		keys.add(COL_SCOPE_SCHEMA);
		keys.add(COL_SCOPE_TABLE);
		keys.add(COL_SOURCE_DATA_TYPE);
		keys.add("IS_AUTOINCREMENT");
		keys.add("IS_GENERATEDCOLUMN");
		return keys;
	}

	@Override
	public ResultSet getColumnPrivileges(String catalog, String schema, String table, String columnNamePattern)
			throws SQLException {

		assertSchemaIsPublicOrNull(schema);
		validateCatalog(catalog);

		var keys = List.of(COL_TABLE_CAT, COL_TABLE_SCHEM, COL_TABLE_NAME, COL_COLUMN_NAME, COL_GRANTOR, COL_GRANTEE,
				COL_PRIVILEGE, COL_IS_GRANTABLE);
		return emptyResultSet(keys);
	}

	@Override
	public ResultSet getTablePrivileges(String catalog, String schemaPattern, String tableNamePattern)
			throws SQLException {

		assertSchemaIsPublicOrNull(schemaPattern);
		validateCatalog(catalog);

		var keys = List.of(COL_TABLE_CAT, COL_TABLE_SCHEM, COL_TABLE_NAME, COL_GRANTOR, COL_GRANTEE, COL_PRIVILEGE,
				COL_IS_GRANTABLE);
		return emptyResultSet(keys);
	}

	@Override
	public ResultSet getBestRowIdentifier(String catalog, String schema, String table, int scope, boolean nullable)
			throws SQLException {

		assertSchemaIsPublicOrNull(schema);
		validateCatalog(catalog);

		var keys = List.of(COL_SCOPE, COL_COLUMN_NAME, COL_DATA_TYPE, COL_TYPE_NAME, COL_COLUMN_SIZE, COL_BUFFER_LENGTH,
				COL_DECIMAL_DIGITS, COL_PSEUDO_COLUMN);
		return emptyResultSet(keys);
	}

	@Override
	public ResultSet getVersionColumns(String catalog, String schema, String table) throws SQLException {

		assertSchemaIsPublicOrNull(schema);
		validateCatalog(catalog);

		var keys = List.of(COL_SCOPE, COL_COLUMN_NAME, COL_DATA_TYPE, COL_TYPE_NAME, COL_COLUMN_SIZE, COL_BUFFER_LENGTH,
				COL_DECIMAL_DIGITS, COL_PSEUDO_COLUMN);
		return emptyResultSet(keys);
	}

	@SuppressWarnings("squid:S3776") // Yep, this is complex.
	@Override
	public ResultSet getPrimaryKeys(String catalog, String schema, String table) throws SQLException {
		assertSchemaIsPublicOrNull(schema);
		var targetCatalog = resolveCatalog(catalog);

		var keys = new ArrayList<String>();
		keys.add(COL_TABLE_CATALOG);
		keys.add(COL_TABLE_SCHEM);
		keys.add(COL_TABLE_NAME);
		keys.add(COL_COLUMN_NAME);
		keys.add(COL_KEY_SEQ);
		keys.add(COL_PK_NAME);
		List<Value[]> resultRows = List.of();

		if (table != null) {
			var finalTable = table;
			boolean relationshipChecked = false;
			// Check if it is a virtual table and extract the relationship name
			if (table.matches(".+?_.+?_.+?")) {
				var relationships = getTablesOfCatalog(targetCatalog, schema, table,
						new String[] { TABLE_TYPE_RELATIONSHIP });
				if (relationships.next()) {
					relationshipChecked = true;
					finalTable = relationships.getString(COL_REMARKS).split("\n")[1].trim();
				}
				relationships.close();
			}

			var request = getRequest("getPrimaryKeys", "name", finalTable);
			var pullResponse = doQueryForPullResponse(request, targetCatalog);
			var records = pullResponse.records();

			var uniqueConstraints = new ArrayList<UniqueConstraint>();
			for (var record : records) {
				uniqueConstraints.add(new UniqueConstraint(record.get("name").asString(),
						record.get("labelsOrTypes").asList(Value::asString),
						record.get("properties").asList(Value::asString)));
			}

			// Exactly one unique constraint is fine
			if (uniqueConstraints.size() == 1) {
				resultRows = makeUniqueKeyValues(targetCatalog, DEFAULT_SCHEMA, table, uniqueConstraints);
			}
			// Otherwise we go with element ids if the "table" exists
			else {
				var exists = relationshipChecked;
				if (!exists) {
					var tables = getTablesOfCatalog(targetCatalog, schema, table, new String[] { "TABLE" });
					exists = tables.next();
					tables.close();
				}

				resultRows = exists
						? makeUniqueKeyValues(targetCatalog, DEFAULT_SCHEMA, table,
								List.of(new UniqueConstraint(table + "_elementId", List.of(table), List.of("v$id"))))
						: List.of();

			}
		}

		var runResponse = createRunResponseForStaticKeys(keys);
		var pullResponse = staticPullResponseFor(keys, resultRows);

		return new LocalStatementImpl(this.connection, runResponse, pullResponse).getResultSet();
	}

	private static List<Value[]> makeUniqueKeyValues(String catalog, String schema, String table,
			List<UniqueConstraint> uniqueConstraints) {
		List<Value[]> results = new ArrayList<>();
		for (var uniqueConstraint : uniqueConstraints) {
			for (var i = 0; i < uniqueConstraint.properties.size(); i++) {
				results.add(new Value[] { Values.value(catalog), Values.value(schema), Values.value(table),
						Values.value(uniqueConstraint.properties.get(i)), Values.value(i + 1),
						Values.value(uniqueConstraint.name) });
			}
		}
		return results;
	}

	@Override
	public ResultSet getImportedKeys(String catalog, String schema, String table) throws SQLException {
		return createEmptyKeysResult(catalog, schema);
	}

	@Override
	public ResultSet getExportedKeys(String catalog, String schema, String table) throws SQLException {
		return createEmptyKeysResult(catalog, schema);
	}

	private ResultSet createEmptyKeysResult(String catalog, String schema) throws SQLException {
		assertSchemaIsPublicOrNull(schema);
		validateCatalog(catalog);

		var keys = new ArrayList<String>();
		return createKeysResultSet(keys);
	}

	private ResultSet createKeysResultSet(ArrayList<String> keys) throws SQLException {
		keys.add(COL_PKTABLE_CAT);
		keys.add(COL_PKTABLE_SCHEM);
		keys.add(COL_PKTABLE_NAME);
		keys.add(COL_PKCOLUMN_NAME);
		keys.add(COL_FKTABLE_CAT);
		keys.add(COL_FKTABLE_SCHEM);
		keys.add(COL_FKTABLE_NAME);
		keys.add(COL_FKCOLUMN_NAME);
		keys.add(COL_KEY_SEQ);
		keys.add(COL_UPDATE_RULE);
		keys.add(COL_DELETE_RULE);
		keys.add(COL_FK_NAME);
		keys.add(COL_PK_NAME);
		keys.add(COL_DEFERRABILITY);

		var runResponse = createRunResponseForStaticKeys(keys);
		var pullResponse = createEmptyPullResponse();

		return new LocalStatementImpl(this.connection, runResponse, pullResponse).getResultSet();
	}

	@Override
	public ResultSet getCrossReference(String parentCatalog, String parentSchema, String parentTable,
			String foreignCatalog, String foreignSchema, String foreignTable) throws SQLException {

		assertSchemaIsPublicOrNull(parentSchema);
		validateCatalog(parentCatalog);
		assertSchemaIsPublicOrNull(foreignSchema);
		validateCatalog(foreignCatalog);

		// TODO the remarks on element ids in relationships from getColumns should be
		// duplicated here in a meaningful way
		var keys = List.of(COL_PKTABLE_CAT, COL_PKTABLE_SCHEM, COL_PKTABLE_NAME, COL_PKCOLUMN_NAME, COL_FKTABLE_CAT,
				COL_FKTABLE_SCHEM, COL_FKTABLE_NAME, COL_FKCOLUMN_NAME, COL_KEY_SEQ, COL_UPDATE_RULE, COL_DELETE_RULE,
				COL_FK_NAME, COL_PK_NAME, COL_DEFERRABILITY);
		return emptyResultSet(keys);
	}

	@Override
	public ResultSet getTypeInfo() throws SQLException {

		var keys = List.of(COL_TYPE_NAME, COL_DATA_TYPE, COL_PRECISION, COL_LITERAL_PREFIX, COL_LITERAL_SUFFIX,
				COL_CREATE_PARAMS, COL_NULLABLE, COL_CASE_SENSITIVE, COL_SEARCHABLE, COL_UNSIGNED_ATTRIBUTE,
				COL_FIXED_PREC_SCALE, COL_AUTO_INCREMENT, COL_LOCAL_TYPE_NAME, COL_MINIMUM_SCALE, COL_MAXIMUM_SCALE,
				COL_SQL_DATA_TYPE, COL_SQL_DATETIME_SUB, COL_NUM_PREC_RADIX);

		var values = new ArrayList<Value[]>();
		for (var type : Type.values()) {
			var sqlType = Neo4jConversions.toSqlType(type);
			int columnSearchable;
			if (type == Type.STRING) {
				columnSearchable = DatabaseMetaData.typeSearchable;
			}
			else if (type != Type.RELATIONSHIP) {
				columnSearchable = DatabaseMetaData.typePredBasic;
			}
			else {
				columnSearchable = DatabaseMetaData.typePredNone;
			}
			var row = new Value[] { Values.value(type.name()), Values.value(sqlType), getMaxPrecision(sqlType),
					Values.NULL, Values.NULL, Values.NULL, Values.value(DatabaseMetaData.typeNullable),
					Values.value(type == Type.STRING), Values.value(columnSearchable), Values.value(false),
					Values.value(false), Values.NULL, Values.NULL, Values.NULL, Values.NULL, Values.NULL, Values.NULL,
					Values.value(10), };
			values.add(row);
		}

		var runResponse = createRunResponseForStaticKeys(keys);
		var pullResponse = staticPullResponseFor(keys, values);
		return new LocalStatementImpl(this.connection, runResponse, pullResponse).getResultSet();

	}

	@Override
	public ResultSet getIndexInfo(String catalog, String schema, String table, boolean unique, boolean approximate)
			throws SQLException {
		assertSchemaIsPublicOrNull(schema);
		var targetCatalog = resolveCatalog(catalog);

		var intermediateResults = new ArrayList<>();
		var request = getRequest("getIndexInfo", "name", FormattedSearchPattern.of(table), "unique", unique);
		try (var rs = doQueryForResultSet(request, targetCatalog)) {
			while (rs.next()) {
				intermediateResults.add(Map.of("name", rs.getString("name"), "tableName",
						rs.getObject("labelsOrTypes", Value.class).asList().get(0), "properties",
						rs.getObject("properties"), "owningConstraint", rs.getObject("owningConstraint", Value.class)));
			}
		}
		return doQueryForResultSet(getRequest("getIndexInfo.flattening", "results", intermediateResults, "type",
				DatabaseMetaData.tableIndexOther), targetCatalog);
	}

	@Override
	public boolean supportsResultSetType(int type) {
		return type == ResultSet.TYPE_FORWARD_ONLY;
	}

	@Override
	public boolean supportsResultSetConcurrency(int type, int concurrency) {
		return type == ResultSet.TYPE_FORWARD_ONLY && concurrency == ResultSet.CONCUR_READ_ONLY;
	}

	@Override
	public boolean ownUpdatesAreVisible(int type) {
		return true;
	}

	@Override
	public boolean ownDeletesAreVisible(int type) {
		return true;
	}

	@Override
	public boolean ownInsertsAreVisible(int type) {
		return true;
	}

	@Override
	public boolean othersUpdatesAreVisible(int type) {
		return true;
	}

	@Override
	public boolean othersDeletesAreVisible(int type) {
		return true;
	}

	@Override
	public boolean othersInsertsAreVisible(int type) {
		return true;
	}

	@Override
	public boolean updatesAreDetected(int type) {
		return false;
	}

	@Override
	public boolean deletesAreDetected(int type) {
		return false;
	}

	@Override
	public boolean insertsAreDetected(int type) {
		return false;
	}

	@Override
	public boolean supportsBatchUpdates() {
		return true;
	}

	@Override
	public ResultSet getUDTs(String catalog, String schemaPattern, String typeNamePattern, int[] types)
			throws SQLException {

		assertSchemaIsPublicOrNull(schemaPattern);
		validateCatalog(catalog);

		var keys = List.of(COL_TYPE_CAT, COL_TYPE_SCHEM, COL_TYPE_NAME, "CLASS_NAME", COL_DATA_TYPE, COL_REMARKS,
				"BASE_TYPE");
		return emptyResultSet(keys);
	}

	@Override
	public Connection getConnection() {
		return this.connection;
	}

	@Override
	public boolean supportsSavepoints() {
		return false;
	}

	/**
	 * The named parameter syntax in our {@link java.sql.CallableStatement} implementation
	 * {@link Neo4jCallableStatement} supports both {@code $name} and {@code :name}
	 * syntax. Named ordinalParameters cannot be mixed with parameter placeholders
	 * ({@literal ?}).
	 * @return always {@literal true}
	 */
	@Override
	public boolean supportsNamedParameters() {
		return true;
	}

	@Override
	public boolean supportsMultipleOpenResults() {
		return false;
	}

	@Override
	public boolean supportsGetGeneratedKeys() {
		return false;
	}

	@Override
	public ResultSet getSuperTypes(String catalog, String schemaPattern, String typeNamePattern) throws SQLException {

		assertSchemaIsPublicOrNull(schemaPattern);
		validateCatalog(catalog);

		var keys = List.of(COL_TYPE_CAT, COL_TYPE_SCHEM, COL_TYPE_NAME, COL_SUPERTYPE_CAT, COL_SUPERTYPE_SCHEM,
				COL_SUPERTYPE_NAME);
		return emptyResultSet(keys);
	}

	@Override
	public ResultSet getSuperTables(String catalog, String schemaPattern, String tableNamePattern) throws SQLException {

		assertSchemaIsPublicOrNull(schemaPattern);
		validateCatalog(catalog);

		var keys = List.of(COL_TABLE_CAT, COL_TABLE_SCHEM, COL_TABLE_NAME, COL_SUPERTABLE_NAME);
		return emptyResultSet(keys);
	}

	@Override
	public ResultSet getAttributes(String catalog, String schemaPattern, String typeNamePattern,
			String attributeNamePattern) throws SQLException {

		assertSchemaIsPublicOrNull(schemaPattern);
		validateCatalog(catalog);

		var keys = List.of(COL_TYPE_CAT, COL_TYPE_SCHEM, COL_TYPE_NAME, COL_ATTR_NAME, COL_DATA_TYPE,
				COL_ATTR_TYPE_NAME, COL_ATTR_SIZE, COL_DECIMAL_DIGITS, COL_NUM_PREC_RADIX, COL_NULLABLE, COL_REMARKS,
				COL_ATTR_DEF, COL_SQL_DATA_TYPE, COL_SQL_DATETIME_SUB, COL_CHAR_OCTET_LENGTH, COL_ORDINAL_POSITION,
				COL_IS_NULLABLE, COL_SCOPE_CATALOG, COL_SCOPE_SCHEMA, COL_SCOPE_TABLE, COL_SOURCE_DATA_TYPE);
		return emptyResultSet(keys);
	}

	@Override
	public boolean supportsResultSetHoldability(int holdability) {
		return holdability == ResultSet.CLOSE_CURSORS_AT_COMMIT;
	}

	@Override
	public int getResultSetHoldability() {
		return ResultSet.CLOSE_CURSORS_AT_COMMIT;
	}

	@Override
	public int getDatabaseMajorVersion() throws SQLException {
		return Integer.parseInt(getDatabaseProductVersion().split("\\.")[0]);
	}

	@Override
	public int getDatabaseMinorVersion() throws SQLException {
		var val = getDatabaseProductVersion().split("\\.")[1];
		var dash = val.indexOf("-");
		return Integer.parseInt(val.substring(0, (dash < 0) ? val.length() : dash));
	}

	@Override
	public int getJDBCMajorVersion() {
		return 4;
	}

	@Override
	public int getJDBCMinorVersion() {
		return 3;
	}

	@Override
	public int getSQLStateType() {
		return DatabaseMetaData.sqlStateSQL;
	}

	@Override
	public boolean locatorsUpdateCopy() {
		return true;
	}

	@Override
	public boolean supportsStatementPooling() {
		return false;
	}

	@Override
	public RowIdLifetime getRowIdLifetime() {
		return RowIdLifetime.ROWID_UNSUPPORTED;
	}

	@Override
	public ResultSet getSchemas() throws SQLException {
		return getSchemas0(getCatalogsWithMetadata());
	}

	/**
	 * Creates the result of {@link #getSchemas()}: Each catalog has exactly one schema,
	 * {@code public}. The rows are ordered by {@code TABLE_CATALOG}, as required by the
	 * spec.
	 * @param catalogs the catalogs, ordered by name
	 * @return the schemas of the given catalogs
	 * @throws SQLException if the result set cannot be created
	 */
	private ResultSet getSchemas0(List<String> catalogs) throws SQLException {
		var keys = new ArrayList<String>();
		keys.add(COL_TABLE_SCHEM);
		keys.add(COL_TABLE_CATALOG);

		var runResponse = createRunResponseForStaticKeys(keys);
		var pullResponse = staticPullResponseFor(keys,
				catalogs.stream()
					.map(catalog -> new Value[] { Values.value(DEFAULT_SCHEMA), Values.value(catalog) })
					.toList());
		return new LocalStatementImpl(this.connection, runResponse, pullResponse).getResultSet();
	}

	@Override
	public ResultSet getSchemas(String catalog, String schemaPattern) throws SQLException {
		// A catalog of literal null means that the catalog must not be used to narrow
		// down the search
		var targetCatalog = (catalog != null) ? resolveCatalog(catalog) : null;

		var thePattern = Objects.requireNonNullElse(schemaPattern, DEFAULT_SCHEMA).trim().replace("%", ".*");
		if (thePattern.isEmpty() || DEFAULT_SCHEMA.matches("(?i)" + thePattern)) {
			return getSchemas0((targetCatalog != null) ? List.of(targetCatalog) : getCatalogsWithMetadata());
		}

		// return an empty result set if anything other than public is asked for.
		var keys = new ArrayList<String>();
		keys.add(COL_TABLE_SCHEM);
		keys.add(COL_TABLE_CATALOG);
		// return RS with just public in it
		PullResponse pullResponse = createEmptyPullResponse();

		var runResponse = createRunResponseForStaticKeys(keys);

		return new LocalStatementImpl(this.connection, runResponse, pullResponse).getResultSet();
	}

	@Override
	public boolean supportsStoredFunctionsUsingCallSyntax() {
		return true;
	}

	@Override
	public boolean autoCommitFailureClosesAllResultSets() {
		return true;
	}

	@Override
	public ResultSet getClientInfoProperties() throws SQLException {

		var keys = List.of("NAME", "MAX_LEN", "DEFAULT_VALUE", "DESCRIPTION");
		var values = new ArrayList<Value[]>();
		for (var property : SUPPORTED_CLIENT_INFO_PROPERTIES) {
			values.add(new Value[] { Values.value(property.name()), Values.value(65536), Values.NULL,
					Values.value(property.description()) });
		}
		var runResponse = createRunResponseForStaticKeys(keys);
		var pullResponse = staticPullResponseFor(keys, values);

		return new LocalStatementImpl(this.connection, runResponse, pullResponse).getResultSet();
	}

	static boolean isSupportedClientInfoProperty(String name) {
		return SUPPORTED_CLIENT_INFO_PROPERTIES.stream().anyMatch(p -> p.name().equals(name));
	}

	@Override
	public ResultSet getFunctions(String catalog, String schemaPattern, String functionNamePattern)
			throws SQLException {
		assertSchemaIsPublicOrNull(schemaPattern);
		var targetCatalog = resolveCatalog(catalog);

		return doQueryForResultSet(
				getRequest("getFunctions", "name", functionNamePattern, "functionType",
						DatabaseMetaData.functionResultUnknown, "catalogAsParameterWorkaround", targetCatalog),
				targetCatalog);
	}

	@Override
	public ResultSet getFunctionColumns(String catalog, String schemaPattern, String functionNamePattern,
			String columnNamePattern) throws SQLException {

		assertSchemaIsPublicOrNull(schemaPattern);
		var targetCatalog = resolveCatalog(catalog);

		var intermediateResults = getArgumentDescriptions("FUNCTIONS", functionNamePattern, targetCatalog);

		return doQueryForResultSet(getRequest("getFunctionColumns", "results", intermediateResults, "columnNamePattern",
				columnNamePattern, "columnType", DatabaseMetaData.functionColumnIn, "nullable",
				DatabaseMetaData.functionNullableUnknown, "catalogAsParameterWorkaround", targetCatalog, "returnType",
				DatabaseMetaData.functionColumnResult), targetCatalog);
	}

	private List<Map<String, Object>> getArgumentDescriptions(String category, String namePattern, String catalog)
			throws SQLException {

		// Tja.
		// SHOW procedures and SHOW functions are massively not composable, and so they
		// don't fly with UNWIND and WITH
		// The second query is just more maintainable than having yet another dance for
		// creating correct, fake pull responses

		List<Map<String, Object>> intermediateResults = new ArrayList<>();
		var request = getRequest("getArgumentDescriptions", "name", namePattern);
		request = new Request(request.query.formatted(category), request.args);
		try (var rs = doQueryForResultSet(request, catalog)) {
			while (rs.next()) {
				intermediateResults.add(Map.of("name", rs.getString("name"), "description", rs.getString("description"),
						"argumentDescriptions", rs.getObject("argumentDescription"), "returnDescriptions",
						rs.getObject("returnDescription")));
			}
		}
		return intermediateResults;
	}

	@Override
	public ResultSet getPseudoColumns(String catalog, String schemaPattern, String tableNamePattern,
			String columnNamePattern) throws SQLException {

		assertSchemaIsPublicOrNull(schemaPattern);
		validateCatalog(catalog);

		// TODO the generated v$id columns should really move her
		var keys = List.of(COL_TABLE_CAT, COL_TABLE_SCHEM, COL_TABLE_NAME, COL_COLUMN_NAME, COL_DATA_TYPE,
				COL_COLUMN_SIZE, COL_DECIMAL_DIGITS, COL_NUM_PREC_RADIX, COL_COLUMN_USAGE, COL_REMARKS,
				COL_CHAR_OCTET_LENGTH, COL_IS_NULLABLE);
		return emptyResultSet(keys);
	}

	private ResultSet emptyResultSet(List<String> keys) throws SQLException {
		var runResponse = createRunResponseForStaticKeys(keys);
		var pullResponse = staticPullResponseFor(keys, List.of());
		return new LocalStatementImpl(this.connection, runResponse, pullResponse).getResultSet();
	}

	@Override
	public boolean generatedKeyAlwaysReturned() {
		return false;
	}

	@Override
	public <T> T unwrap(Class<T> iface) throws SQLException {
		if (iface.isAssignableFrom(getClass())) {
			return iface.cast(this);
		}
		else {
			throw new Neo4jException(withReason("This object does not implement the given interface"));
		}
	}

	@Override
	public boolean isWrapperFor(Class<?> iface) throws SQLException {
		return iface.isAssignableFrom(getClass());
	}

	private static RunResponse createRunResponseForStaticKeys(List<String> keys) {
		return new RunResponse() {
			@Override
			public long queryId() {
				return 0;
			}

			@Override
			public List<String> keys() {
				return keys;
			}
		};
	}

	private static PullResponse createEmptyPullResponse() {
		return new PullResponse() {
			@Override
			public List<Record> records() {
				return Collections.emptyList();
			}

			@Override
			public Optional<ResultSummary> resultSummary() {
				return Optional.empty();
			}

			@Override
			public boolean hasMore() {
				return false;
			}
		};
	}

	private static void assertSchemaIsPublicOrNull(String schemaPattern) throws SQLException {
		if (schemaPattern != null && !DEFAULT_SCHEMA.equalsIgnoreCase(schemaPattern)) {
			throw new Neo4jException(withReason("Schema must be public or null (was '%s')".formatted(schemaPattern)));
		}
	}

	/**
	 * Resolves the catalog passed to a metadata method to the database the metadata is
	 * retrieved from. {@literal null}, the empty or blank string and the current database
	 * name all resolve to the current database. Any other name must be one of the
	 * {@link #getCatalogs() catalogs} and is resolved to its name as stored in Neo4j.
	 * @param catalog the catalog passed to a metadata method
	 * @return the name of the database to retrieve metadata from
	 * @throws SQLException if the catalog is not available
	 */
	private String resolveCatalog(String catalog) throws SQLException {
		var currentCatalog = getSingleCatalog();
		if (catalog == null || catalog.isBlank() || catalog.trim().equalsIgnoreCase(currentCatalog)) {
			return currentCatalog;
		}

		var requestedCatalog = catalog.trim();
		if (isVirtualGraph()) {
			// The virtual graph schema is retrieved from the DBMS and is not tied to a
			// specific database
			throw new Neo4jException(withReason(
					"Catalog '%s' is not available, metadata for virtual graphs is only available for the current catalog '%s'"
						.formatted(catalog, currentCatalog)));
		}
		for (var name : getCatalogNames()) {
			if (requestedCatalog.equalsIgnoreCase(name)) {
				return name;
			}
		}
		throw new Neo4jException(withReason("Catalog '%s' is not available in this Neo4j instance".formatted(catalog)));
	}

	/**
	 * {@return the names of all catalogs as reported by {@link #getCatalogs()}, ordered
	 * by name and without duplicates}
	 * @throws SQLException if the catalogs cannot be retrieved
	 */
	private List<String> getCatalogNames() throws SQLException {
		// In a cluster, a database is listed once per server
		var names = new LinkedHashSet<String>();
		try (var catalogs = getCatalogs()) {
			while (catalogs.next()) {
				names.add(catalogs.getString(COL_TABLE_CAT));
			}
		}
		return List.copyOf(names);
	}

	/**
	 * {@return the catalogs for which metadata is available}
	 * @throws SQLException if the catalogs cannot be retrieved
	 */
	private List<String> getCatalogsWithMetadata() throws SQLException {
		// Same restriction as in resolveCatalog: Metadata for virtual graphs is only
		// available for the current catalog
		return isVirtualGraph() ? List.of(getSingleCatalog()) : getCatalogNames();
	}

	/**
	 * Validates the catalog for metadata methods that don't need to query a database.
	 * @param catalog the catalog passed to a metadata method
	 * @throws SQLException if the catalog is not available
	 */
	private void validateCatalog(String catalog) throws SQLException {
		if (catalog != null && !catalog.isBlank()) {
			resolveCatalog(catalog);
		}
	}

	private boolean isCurrentCatalog(String catalog) throws SQLException {
		return getSingleCatalog().equalsIgnoreCase(catalog);
	}

	/**
	 * To have a central point to get the current catalog.
	 * @return the current catalog (database) of this connection
	 */
	private String getSingleCatalog() throws SQLException {
		return this.connection.unwrap(Neo4jConnection.class).getDatabaseName();
	}

	private PullResponse doQueryForPullResponse(Request request) throws SQLException {
		return doQueryForPullResponse(request, null);
	}

	private PullResponse doQueryForPullResponse(Request request, String catalog) throws SQLException {
		var response = doQuery(request, catalog);
		return response.pullResponse;
	}

	private ResultSet doQueryForResultSet(Request request) throws SQLException {
		return doQueryForResultSet(request, null);
	}

	private ResultSet doQueryForResultSet(Request request, String catalog) throws SQLException {
		var response = doQuery(request, catalog);

		return new LocalStatementImpl(this.connection, response.runFuture.join(), response.pullResponse).getResultSet();
	}

	/**
	 * Runs a metadata query.
	 * @param request the query to run
	 * @param catalog the catalog (database) to run the query against, {@literal null} for
	 * the current one
	 * @return the responses
	 * @throws SQLException if the query fails
	 */
	private QueryAndRunResponse doQuery(Request request, String catalog) throws SQLException {
		var transaction = this.connection.unwrap(ConnectionImpl.class).newMetadataTransaction(Map.of(), catalog);
		var responses = transaction.runAndPull(request.query, request.args, -1, 0);
		transaction.commit();
		return new QueryAndRunResponse(responses.pullResponse(),
				CompletableFuture.completedFuture(responses.runResponse()));
	}

	@Override
	public DatabaseMetaData flush() {
		this.tablesCache.clear();
		return this;
	}

	private record Request(String query, Map<String, Object> args) {

	}

	private record QueryAndRunResponse(PullResponse pullResponse, CompletableFuture<RunResponse> runFuture) {
	}

	private record UniqueConstraint(String name, List<String> labelsOrTypes, List<String> properties) {
	}

	private record ClientInfoProperty(String name, String description) {
	}

	private record GetTablesCacheKey(String catalog, String schemaPattern, String tableNamePattern, String[] types) {
		@Override
		public boolean equals(Object o) {
			if (!(o instanceof GetTablesCacheKey that)) {
				return false;
			}
			return Objects.equals(this.catalog, that.catalog) && Objects.deepEquals(this.types, that.types)
					&& Objects.equals(this.schemaPattern, that.schemaPattern)
					&& Objects.equals(this.tableNamePattern, that.tableNamePattern);
		}

		@Override
		public int hashCode() {
			return Objects.hash(this.catalog, this.schemaPattern, this.tableNamePattern, Arrays.hashCode(this.types));
		}

		@Override
		public String toString() {
			return "GetTablesCacheKey{" + "catalog='" + this.catalog + '\'' + ", schemaPattern='" + this.schemaPattern
					+ '\'' + ", tableNamePattern='" + this.tableNamePattern + '\'' + ", types="
					+ Arrays.toString(this.types) + '}';
		}
	}

	private record GetTablesCacheValue(RunResponse runResponse, PullResponse pullResponse) {

		static GetTablesCacheValue of(Collection<VgTable> tables) throws SQLException {

			var keys = new ArrayList<String>();
			var recordComponents = VgTable.class.getRecordComponents();
			var columnCount = recordComponents.length;

			for (var recordComponent : recordComponents) {
				keys.add(recordComponent.getName());
			}

			var values = new ArrayList<Value[]>();
			for (var table : tables) {
				var row = new Value[columnCount];
				int i = 0;
				for (var recordComponent : recordComponents) {
					var accessor = recordComponent.getAccessor();
					try {
						var value = Values.value(accessor.invoke(table));
						row[i++] = value;
					}
					catch (IllegalAccessException | InvocationTargetException ex) {
						throw new SQLException(ex);
					}
				}
				values.add(row);
			}
			var response = createRunResponseForStaticKeys(keys);
			var pull = staticPullResponseFor(keys, values);
			return new GetTablesCacheValue(response, pull);
		}

		static GetTablesCacheValue of(ResultSet resultSet) throws SQLException {
			var keys = new ArrayList<String>();
			var metaData = resultSet.getMetaData();
			var columnCount = metaData.getColumnCount();
			for (int i = 1; i <= columnCount; ++i) {
				keys.add(metaData.getColumnName(i));
			}
			var values = new ArrayList<Value[]>();
			while (resultSet.next()) {
				var row = new Value[columnCount];
				for (int i = 1; i <= columnCount; ++i) {
					row[i - 1] = resultSet.getObject(i, Value.class);
				}
				values.add(row);
			}
			var response = createRunResponseForStaticKeys(keys);
			var pull = staticPullResponseFor(keys, values);
			return new GetTablesCacheValue(response, pull);
		}
	}

	private record VgTable(String TABLE_CAT, String TABLE_SCHEM, String TABLE_NAME, String TABLE_TYPE, String REMARKS,
			String TYPE_CAT, String TYPE_SCHEM, String TYPE_NAME, String SELF_REFERENCES_COL_NAME) {
	}

	record FormattedSearchPattern(String value) implements AsValue {

		static FormattedSearchPattern of(String input) {

			if (input == null || input.isBlank()) {
				return new FormattedSearchPattern(null);
			}

			BiFunction<Integer, Integer, String> quoteAndEscape = (start, end) -> {
				var part = input.substring(start, end);
				if (part.isEmpty()) {
					return "";
				}
				return Pattern.quote(PATTERN_ESCAPED_SQL_SEARCH_WILDCARDS.matcher(part).replaceAll("$1"));
			};

			var matcher = PATTERN_VALID_SQL_SEARCH_WILDCARDS.matcher(input);
			var result = new StringBuilder();

			var lastStart = new AtomicInteger(0);
			matcher.results().forEach(matchResult -> {
				result.append(quoteAndEscape.apply(lastStart.getAndSet(matchResult.end()), matchResult.start()));
				var replacement = switch (matchResult.group()) {
					case "_" -> ".?+";
					case "%" -> ".*+";
					default -> "";
				};
				result.append(replacement);
			});
			result.append(quoteAndEscape.apply(lastStart.get(), input.length()));
			return new FormattedSearchPattern(result.toString());
		}

		@Override
		public Value asValue() {
			return (this.value != null) ? Values.value(this.value) : Values.NULL;
		}

		boolean matches(String target) {
			return target == null || this.value == null || Pattern.compile(this.value).asMatchPredicate().test(target);
		}

		boolean isNull() {
			return this.value == null;
		}
	}

}
