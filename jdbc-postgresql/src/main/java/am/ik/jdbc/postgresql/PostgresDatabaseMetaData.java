package am.ik.jdbc.postgresql;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.RowIdLifetime;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * What the driver tells of the server and of itself: who they are, how names are kept,
 * what the server's SQL and a statement and a result set of this driver can do, and the
 * tables, columns, keys and indexes, asked of the catalog ({@code pg_catalog}, PostgreSQL
 * documentation, "System Catalogs"). A catalog of JDBC is a database, and a session sees
 * the objects of its own.
 */
final class PostgresDatabaseMetaData extends UnsupportedDatabaseMetaData {

	private final PostgresConnection connection;

	private final Session session;

	PostgresDatabaseMetaData(PostgresConnection connection, Session session) {
		this.connection = connection;
		this.session = session;
	}

	// Who.

	@Override
	public Connection getConnection() throws SQLException {
		return this.connection;
	}

	@Override
	public String getURL() throws SQLException {
		return this.session.target().url;
	}

	@Override
	public String getUserName() throws SQLException {
		return this.session.target().user;
	}

	@Override
	public String getDatabaseProductName() throws SQLException {
		return "PostgreSQL";
	}

	@Override
	public @Nullable String getDatabaseProductVersion() throws SQLException {
		return this.session.parameter("server_version");
	}

	@Override
	public int getDatabaseMajorVersion() throws SQLException {
		return version(0);
	}

	@Override
	public int getDatabaseMinorVersion() throws SQLException {
		return version(1);
	}

	// A number of the server's version, as 17 and 2 of "17.2 (Debian 17.2-1)".
	private int version(int part) {
		String version = this.session.parameter("server_version");
		int at = 0;
		int number = 0;
		for (int seen = 0; version != null && seen <= part; seen++) {
			number = 0;
			boolean digits = false;
			while (at < version.length() && Character.isDigit(version.charAt(at))) {
				number = number * 10 + (version.charAt(at++) - '0');
				digits = true;
			}
			if (!digits || (seen < part && (at >= version.length() || version.charAt(at++) != '.'))) {
				return 0;
			}
		}
		return number;
	}

	@Override
	public String getDriverName() throws SQLException {
		return PostgresDriver.NAME;
	}

	@Override
	public String getDriverVersion() throws SQLException {
		return PostgresDriver.MAJOR_VERSION + "." + PostgresDriver.MINOR_VERSION;
	}

	@Override
	public int getDriverMajorVersion() {
		return PostgresDriver.MAJOR_VERSION;
	}

	@Override
	public int getDriverMinorVersion() {
		return PostgresDriver.MINOR_VERSION;
	}

	@Override
	public int getJDBCMajorVersion() throws SQLException {
		return 4;
	}

	@Override
	public int getJDBCMinorVersion() throws SQLException {
		return 3;
	}

	@Override
	public boolean isReadOnly() throws SQLException {
		return this.connection.isReadOnly();
	}

	// Names (PostgreSQL documentation, "Identifiers and Key Words"): one not quoted is
	// folded to lower case, one in double quotes is kept and told apart by its case.

	@Override
	public String getIdentifierQuoteString() throws SQLException {
		return "\"";
	}

	@Override
	public boolean storesLowerCaseIdentifiers() throws SQLException {
		return true;
	}

	@Override
	public boolean storesUpperCaseIdentifiers() throws SQLException {
		return false;
	}

	@Override
	public boolean storesMixedCaseIdentifiers() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsMixedCaseIdentifiers() throws SQLException {
		return false;
	}

	@Override
	public boolean storesLowerCaseQuotedIdentifiers() throws SQLException {
		return false;
	}

	@Override
	public boolean storesUpperCaseQuotedIdentifiers() throws SQLException {
		return false;
	}

	@Override
	public boolean storesMixedCaseQuotedIdentifiers() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsMixedCaseQuotedIdentifiers() throws SQLException {
		return true;
	}

	@Override
	public String getCatalogTerm() throws SQLException {
		return "database";
	}

	@Override
	public String getSchemaTerm() throws SQLException {
		return "schema";
	}

	@Override
	public String getCatalogSeparator() throws SQLException {
		return ".";
	}

	// Transactions.

	@Override
	public boolean supportsTransactions() throws SQLException {
		return true;
	}

	@Override
	public int getDefaultTransactionIsolation() throws SQLException {
		return Connection.TRANSACTION_READ_COMMITTED;
	}

	@Override
	public boolean supportsTransactionIsolationLevel(int level) throws SQLException {
		return level == Connection.TRANSACTION_READ_UNCOMMITTED || level == Connection.TRANSACTION_READ_COMMITTED
				|| level == Connection.TRANSACTION_REPEATABLE_READ || level == Connection.TRANSACTION_SERIALIZABLE;
	}

	@Override
	public boolean supportsSavepoints() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsDataDefinitionAndDataManipulationTransactions() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsDataManipulationTransactionsOnly() throws SQLException {
		return false;
	}

	@Override
	public boolean dataDefinitionCausesTransactionCommit() throws SQLException {
		return false;
	}

	@Override
	public boolean dataDefinitionIgnoredInTransactions() throws SQLException {
		return false;
	}

	// What a statement and a result set of this driver do.

	@Override
	public boolean supportsBatchUpdates() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsGetGeneratedKeys() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsMultipleResultSets() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsMultipleOpenResults() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsNamedParameters() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsStoredProcedures() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsStatementPooling() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsResultSetType(int type) throws SQLException {
		return type == ResultSet.TYPE_FORWARD_ONLY || type == ResultSet.TYPE_SCROLL_INSENSITIVE;
	}

	@Override
	public boolean supportsResultSetConcurrency(int type, int concurrency) throws SQLException {
		return supportsResultSetType(type) && concurrency == ResultSet.CONCUR_READ_ONLY;
	}

	@Override
	public boolean supportsResultSetHoldability(int holdability) throws SQLException {
		return holdability == ResultSet.HOLD_CURSORS_OVER_COMMIT;
	}

	@Override
	public int getResultSetHoldability() throws SQLException {
		return ResultSet.HOLD_CURSORS_OVER_COMMIT;
	}

	@Override
	public int getSQLStateType() throws SQLException {
		return sqlStateSQL;
	}

	@Override
	public boolean locatorsUpdateCopy() throws SQLException {
		return false;
	}

	@Override
	public boolean usesLocalFiles() throws SQLException {
		return false;
	}

	@Override
	public boolean usesLocalFilePerTable() throws SQLException {
		return false;
	}

	// The server's SQL (PostgreSQL documentation, "SQL Commands", "Queries", "SQL Key
	// Words").

	/**
	 * The server's key words that are not SQL:2003's, asked of the server
	 * ({@code pg_get_keywords}).
	 */
	@Override
	public String getSQLKeywords() throws SQLException {
		// The key words of SQL:2003, reserved and not (the column of SQL:2003 in "SQL Key
		// Words" of the documentation of PostgreSQL 8.4); a local, not a field, so a
		// program holds them only when it asks for them.
		String sql2003 = "a,abs,absolute,action,ada,add,admin,after,all,allocate,alter,always,and,any,are,array,as,"
				+ "asc,asensitive,assertion,assignment,asymmetric,at,atomic,attribute,attributes,authorization,"
				+ "avg,base64,before,begin,bernoulli,between,bigint,binary,blob,boolean,both,breadth,by,c,call,"
				+ "called,cardinality,cascade,cascaded,case,cast,catalog,catalog_name,ceil,ceiling,chain,char,"
				+ "character,characteristics,characters,character_length,character_set_catalog,"
				+ "character_set_name,character_set_schema,char_length,check,class_origin,clob,close,coalesce,"
				+ "cobol,collate,collation,collation_catalog,collation_name,collation_schema,collect,column,"
				+ "column_name,command_function,command_function_code,commit,committed,condition,"
				+ "condition_number,connect,connection,connection_name,constraint,constraints,"
				+ "constraint_catalog,constraint_name,constraint_schema,constructor,contains,content,continue,"
				+ "convert,corr,corresponding,count,covar_pop,covar_samp,create,cross,cube,cume_dist,current,"
				+ "current_date,current_default_transform_group,current_path,current_role,current_time,"
				+ "current_timestamp,current_transform_group_for_type,current_user,cursor,cursor_name,cycle,"
				+ "data,date,datetime_interval_code,datetime_interval_precision,day,deallocate,dec,decimal,"
				+ "declare,default,defaults,deferrable,deferred,defined,definer,degree,delete,dense_rank,depth,"
				+ "deref,derived,desc,describe,descriptor,deterministic,diagnostics,disconnect,dispatch,"
				+ "distinct,document,domain,double,drop,dynamic,dynamic_function,dynamic_function_code,each,"
				+ "element,else,end,end-exec,equals,escape,every,except,exception,exclude,excluding,exec,"
				+ "execute,exists,exp,external,extract,false,fetch,filter,final,first,float,floor,following,"
				+ "for,foreign,fortran,found,free,from,full,function,fusion,g,general,generated,get,global,go,"
				+ "goto,grant,granted,group,grouping,having,hex,hierarchy,hold,hour,identity,immediate,"
				+ "implementation,in,including,increment,indicator,initially,inner,inout,input,insensitive,"
				+ "insert,instance,instantiable,int,integer,intersect,intersection,interval,into,invoker,is,"
				+ "isolation,join,k,key,key_member,key_type,language,large,last,lateral,leading,left,length,"
				+ "level,like,ln,local,localtime,localtimestamp,locator,lower,m,map,mapping,match,matched,max,"
				+ "maxvalue,member,merge,message_length,message_octet_length,message_text,method,min,minute,"
				+ "minvalue,mod,modifies,module,month,more,multiset,mumps,name,names,national,natural,nchar,"
				+ "nclob,nesting,new,next,no,none,normalize,normalized,not,null,nullable,nullif,nulls,number,"
				+ "numeric,object,octets,octet_length,of,old,on,only,open,option,options,or,order,ordering,"
				+ "ordinality,others,out,outer,output,over,overlaps,overlay,overriding,pad,parameter,"
				+ "parameter_mode,parameter_name,parameter_ordinal_position,parameter_specific_catalog,"
				+ "parameter_specific_name,parameter_specific_schema,partial,partition,pascal,path,"
				+ "percentile_cont,percentile_disc,percent_rank,placing,pli,position,power,preceding,precision,"
				+ "prepare,preserve,primary,prior,privileges,procedure,public,range,rank,read,reads,real,"
				+ "recursive,ref,references,referencing,regr_avgx,regr_avgy,regr_count,regr_intercept,regr_r2,"
				+ "regr_slope,regr_sxx,regr_sxy,regr_syy,relative,release,repeatable,restart,restrict,result,"
				+ "return,returned_cardinality,returned_length,returned_octet_length,returned_sqlstate,returns,"
				+ "revoke,right,role,rollback,rollup,routine,routine_catalog,routine_name,routine_schema,row,"
				+ "rows,row_count,row_number,savepoint,scale,schema,schema_name,scope,scope_catalog,scope_name,"
				+ "scope_schema,scroll,search,second,section,security,select,self,sensitive,sequence,"
				+ "serializable,server,server_name,session,session_user,set,sets,similar,simple,size,smallint,"
				+ "some,source,space,specific,specifictype,specific_name,sql,sqlexception,sqlstate,sqlwarning,"
				+ "sqrt,standalone,start,state,statement,static,stddev_pop,stddev_samp,strip,structure,style,"
				+ "subclass_origin,submultiset,substring,sum,symmetric,system,system_user,table,tablesample,"
				+ "table_name,temporary,then,ties,time,timestamp,timezone_hour,timezone_minute,to,"
				+ "top_level_count,trailing,transaction,transactions_committed,transactions_rolled_back,"
				+ "transaction_active,transform,transforms,translate,translation,treat,trigger,trigger_catalog,"
				+ "trigger_name,trigger_schema,trim,true,type,uescape,unbounded,uncommitted,under,union,unique,"
				+ "unknown,unnamed,unnest,update,upper,usage,user,user_defined_type_catalog,"
				+ "user_defined_type_code,user_defined_type_name,user_defined_type_schema,using,value,values,"
				+ "varchar,varying,var_pop,var_samp,version,view,when,whenever,where,whitespace,width_bucket,"
				+ "window,with,within,without,work,wrapper,write,xml,xmlagg,xmlattributes,xmlbinary,xmlcomment,"
				+ "xmlconcat,xmlelement,xmlforest,xmlnamespaces,xmlparse,xmlpi,xmlroot,xmlserialize,year,zone";
		try (ResultSet rows = query(
				"SELECT pg_catalog.string_agg(word, ',' ORDER BY word)"
						+ " FROM pg_catalog.pg_get_keywords() WHERE word <> ALL (pg_catalog.string_to_array(?, ','))",
				sql2003)) {
			rows.next();
			String words = rows.getString(1);
			return words != null ? words : "";
		}
	}

	// The functions of the escape {fn ..}: none, since no escape is read.

	@Override
	public String getNumericFunctions() throws SQLException {
		return Escapes.NUMERIC;
	}

	@Override
	public String getStringFunctions() throws SQLException {
		return Escapes.STRING;
	}

	@Override
	public String getSystemFunctions() throws SQLException {
		return Escapes.SYSTEM;
	}

	@Override
	public String getTimeDateFunctions() throws SQLException {
		return Escapes.TIME_DATE;
	}

	@Override
	public boolean supportsConvert() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsConvert(int fromType, int toType) throws SQLException {
		return false;
	}

	@Override
	public boolean supportsStoredFunctionsUsingCallSyntax() throws SQLException {
		return false;
	}

	/**
	 * The character a pattern of the catalog's queries puts before a % or a _ meant as
	 * itself.
	 */
	@Override
	public String getSearchStringEscape() throws SQLException {
		return "\\";
	}

	/**
	 * A name not quoted may hold a dollar sign after its first character, and any letter
	 * outside ASCII ("Identifiers and Key Words").
	 */
	@Override
	public String getExtraNameCharacters() throws SQLException {
		return "$";
	}

	@Override
	public String getProcedureTerm() throws SQLException {
		return "procedure";
	}

	@Override
	public boolean isCatalogAtStart() throws SQLException {
		return true;
	}

	// NULL sorts as if larger than any other value ("Sorting Rows").

	@Override
	public boolean nullsAreSortedHigh() throws SQLException {
		return true;
	}

	@Override
	public boolean nullsAreSortedLow() throws SQLException {
		return false;
	}

	@Override
	public boolean nullsAreSortedAtStart() throws SQLException {
		return false;
	}

	@Override
	public boolean nullsAreSortedAtEnd() throws SQLException {
		return false;
	}

	@Override
	public boolean nullPlusNonNullIsNull() throws SQLException {
		return true;
	}

	// A table or a function may be out of the user's reach: getTables and getProcedures
	// list every one.

	@Override
	public boolean allProceduresAreCallable() throws SQLException {
		return false;
	}

	@Override
	public boolean allTablesAreSelectable() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsAlterTableWithAddColumn() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsAlterTableWithDropColumn() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsColumnAliasing() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsTableCorrelationNames() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsDifferentTableCorrelationNames() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsExpressionsInOrderBy() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsOrderByUnrelated() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsGroupBy() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsGroupByUnrelated() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsGroupByBeyondSelect() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsLikeEscapeClause() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsMultipleTransactions() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsNonNullableColumns() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsMinimumSQLGrammar() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsCoreSQLGrammar() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsExtendedSQLGrammar() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsANSI92EntryLevelSQL() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsANSI92IntermediateSQL() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsANSI92FullSQL() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsIntegrityEnhancementFacility() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsOuterJoins() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsFullOuterJoins() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsLimitedOuterJoins() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsSchemasInDataManipulation() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsSchemasInProcedureCalls() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsSchemasInTableDefinitions() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsSchemasInIndexDefinitions() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsSchemasInPrivilegeDefinitions() throws SQLException {
		return true;
	}

	// A name may be qualified by its database only where that is the session's own.

	@Override
	public boolean supportsCatalogsInDataManipulation() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsCatalogsInProcedureCalls() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsCatalogsInTableDefinitions() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsCatalogsInIndexDefinitions() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsCatalogsInPrivilegeDefinitions() throws SQLException {
		return false;
	}

	// No cursor of a result set is named (setCursorName is refused).

	@Override
	public boolean supportsPositionedDelete() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsPositionedUpdate() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsSelectForUpdate() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsSubqueriesInComparisons() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsSubqueriesInExists() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsSubqueriesInIns() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsSubqueriesInQuantifieds() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsCorrelatedSubqueries() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsUnion() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsUnionAll() throws SQLException {
		return true;
	}

	// A result set holds its rows over a commit and a rollback, but one read in pieces
	// (setFetchSize) only the piece it has.

	@Override
	public boolean supportsOpenCursorsAcrossCommit() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsOpenCursorsAcrossRollback() throws SQLException {
		return false;
	}

	@Override
	public boolean supportsOpenStatementsAcrossCommit() throws SQLException {
		return true;
	}

	@Override
	public boolean supportsOpenStatementsAcrossRollback() throws SQLException {
		return true;
	}

	@Override
	public boolean autoCommitFailureClosesAllResultSets() throws SQLException {
		return false;
	}

	@Override
	public boolean generatedKeyAlwaysReturned() throws SQLException {
		return true;
	}

	// A result set updates nothing, and sees no change made after its rows were read.

	@Override
	public boolean ownUpdatesAreVisible(int type) throws SQLException {
		return false;
	}

	@Override
	public boolean ownDeletesAreVisible(int type) throws SQLException {
		return false;
	}

	@Override
	public boolean ownInsertsAreVisible(int type) throws SQLException {
		return false;
	}

	@Override
	public boolean othersUpdatesAreVisible(int type) throws SQLException {
		return false;
	}

	@Override
	public boolean othersDeletesAreVisible(int type) throws SQLException {
		return false;
	}

	@Override
	public boolean othersInsertsAreVisible(int type) throws SQLException {
		return false;
	}

	@Override
	public boolean updatesAreDetected(int type) throws SQLException {
		return false;
	}

	@Override
	public boolean deletesAreDetected(int type) throws SQLException {
		return false;
	}

	@Override
	public boolean insertsAreDetected(int type) throws SQLException {
		return false;
	}

	// Limits ("PostgreSQL Limits"): a name is 63 bytes, a table 1600 columns, an index
	// 32,
	// a result 1664; 0 is no limit, or one the documentation does not state.

	@Override
	public int getMaxColumnNameLength() throws SQLException {
		return NAME_LENGTH;
	}

	@Override
	public int getMaxCursorNameLength() throws SQLException {
		return NAME_LENGTH;
	}

	@Override
	public int getMaxSchemaNameLength() throws SQLException {
		return NAME_LENGTH;
	}

	@Override
	public int getMaxProcedureNameLength() throws SQLException {
		return NAME_LENGTH;
	}

	@Override
	public int getMaxCatalogNameLength() throws SQLException {
		return NAME_LENGTH;
	}

	@Override
	public int getMaxTableNameLength() throws SQLException {
		return NAME_LENGTH;
	}

	@Override
	public int getMaxUserNameLength() throws SQLException {
		return NAME_LENGTH;
	}

	private static final int NAME_LENGTH = 63;

	@Override
	public int getMaxColumnsInTable() throws SQLException {
		return 1600;
	}

	@Override
	public int getMaxColumnsInIndex() throws SQLException {
		return 32;
	}

	@Override
	public int getMaxColumnsInSelect() throws SQLException {
		return 1664;
	}

	@Override
	public int getMaxColumnsInGroupBy() throws SQLException {
		return 0;
	}

	@Override
	public int getMaxColumnsInOrderBy() throws SQLException {
		return 0;
	}

	@Override
	public int getMaxTablesInSelect() throws SQLException {
		return 0;
	}

	@Override
	public int getMaxBinaryLiteralLength() throws SQLException {
		return 0;
	}

	@Override
	public int getMaxCharLiteralLength() throws SQLException {
		return 0;
	}

	@Override
	public int getMaxIndexLength() throws SQLException {
		return 0;
	}

	@Override
	public int getMaxRowSize() throws SQLException {
		return 0;
	}

	@Override
	public boolean doesMaxRowSizeIncludeBlobs() throws SQLException {
		return false;
	}

	@Override
	public int getMaxStatementLength() throws SQLException {
		return 0;
	}

	@Override
	public int getMaxStatements() throws SQLException {
		return 0;
	}

	/** The server's {@code max_connections}. */
	@Override
	public int getMaxConnections() throws SQLException {
		try (ResultSet rows = query("SELECT pg_catalog.current_setting('max_connections')::int4")) {
			rows.next();
			return rows.getInt(1);
		}
	}

	@Override
	public RowIdLifetime getRowIdLifetime() throws SQLException {
		return RowIdLifetime.ROWID_UNSUPPORTED;
	}

	@Override
	public boolean isWrapperFor(Class<?> iface) throws SQLException {
		return iface.isInstance(this);
	}

	@Override
	public <T> T unwrap(Class<T> iface) throws SQLException {
		if (iface.isInstance(this)) {
			return iface.cast(this);
		}
		throw Failures.unsupported("An unwrap to " + iface.getName());
	}

	@Override
	public ResultSet getClientInfoProperties() throws SQLException {
		return local(new Rows(new String[] { "NAME", "MAX_LEN", "DEFAULT_VALUE", "DESCRIPTION" },
				new int[] { TypeId.TEXT, TypeId.INT4, TypeId.TEXT, TypeId.TEXT })
			.add("ApplicationName", NAME_LENGTH, "", "The name the server shows for the session"));
	}

	// The catalog. A pattern is LIKE's: % any run of characters, _ any one, a backslash
	// before either for itself; null asks for every name, as a null catalog does. A name
	// that is no pattern is compared whole.

	// The parameters of a query of the catalog, named once: the catalog asked for and
	// the patterns or names of a schema and of a table.
	private static final String GIVEN = "WITH p AS (SELECT ?::text AS cat, ?::text AS schem, ?::text AS tab) ";

	// And the pattern of a column's name.
	private static final String COLUMN = ", q AS (SELECT ?::text AS col)";

	// The object's catalog is the one asked for.
	private static final String CATALOG = "(p.cat IS NULL OR p.cat = pg_catalog.current_database())";

	@Override
	public ResultSet getCatalogs() throws SQLException {
		return query("SELECT datname AS \"TABLE_CAT\" FROM pg_catalog.pg_database WHERE datallowconn ORDER BY 1");
	}

	@Override
	public ResultSet getSchemas() throws SQLException {
		return getSchemas(null, null);
	}

	/** The schemas, but the temporary ones of other sessions. */
	@Override
	public ResultSet getSchemas(@Nullable String catalog, @Nullable String schemaPattern) throws SQLException {
		return query(GIVEN + "SELECT n.nspname AS \"TABLE_SCHEM\", pg_catalog.current_database() AS \"TABLE_CATALOG\""
				+ " FROM pg_catalog.pg_namespace n, p WHERE " + CATALOG
				+ " AND (p.schem IS NULL OR n.nspname LIKE p.schem)"
				+ " AND (n.nspname NOT LIKE 'pg\\_temp\\_%' AND n.nspname NOT LIKE 'pg\\_toast\\_temp\\_%'"
				+ " OR n.oid = pg_catalog.pg_my_temp_schema()) ORDER BY 2, 1", catalog, schemaPattern, null);
	}

	@Override
	public ResultSet getTableTypes() throws SQLException {
		Rows rows = new Rows(new String[] { "TABLE_TYPE" }, new int[] { TypeId.TEXT });
		for (String type : new String[] { "FOREIGN TABLE", "INDEX", "MATERIALIZED VIEW", "PARTITIONED INDEX",
				"PARTITIONED TABLE", "SEQUENCE", "SYSTEM INDEX", "SYSTEM TABLE", "SYSTEM TOAST INDEX",
				"SYSTEM TOAST TABLE", "SYSTEM VIEW", "TABLE", "TEMPORARY INDEX", "TEMPORARY SEQUENCE",
				"TEMPORARY TABLE", "TEMPORARY VIEW", "TYPE", "VIEW" }) {
			rows.add(type);
		}
		return local(rows);
	}

	// What a relation of pg_class is to getTables, by its kind and its schema: the
	// system's (pg_catalog, information_schema, pg_toast), a session's temporary one, or
	// a
	// user's. A method and not a field, as the key words are a local, so a program that
	// asks the catalog nothing holds no text of it.
	private static String tableType() {
		return "CASE WHEN n.nspname = 'pg_toast' THEN CASE c.relkind"
				+ " WHEN 'r' THEN 'SYSTEM TOAST TABLE' WHEN 't' THEN 'SYSTEM TOAST TABLE' WHEN 'i' THEN 'SYSTEM TOAST INDEX' END"
				+ " WHEN n.nspname IN ('pg_catalog', 'information_schema') THEN CASE c.relkind"
				+ " WHEN 'r' THEN 'SYSTEM TABLE' WHEN 'v' THEN 'SYSTEM VIEW' WHEN 'i' THEN 'SYSTEM INDEX' END"
				+ " WHEN n.nspname LIKE 'pg\\_temp\\_%' THEN CASE c.relkind"
				+ " WHEN 'r' THEN 'TEMPORARY TABLE' WHEN 'v' THEN 'TEMPORARY VIEW' WHEN 'i' THEN 'TEMPORARY INDEX'"
				+ " WHEN 'S' THEN 'TEMPORARY SEQUENCE' END"
				+ " ELSE CASE c.relkind WHEN 'r' THEN 'TABLE' WHEN 'p' THEN 'PARTITIONED TABLE' WHEN 'v' THEN 'VIEW'"
				+ " WHEN 'm' THEN 'MATERIALIZED VIEW' WHEN 'S' THEN 'SEQUENCE' WHEN 'f' THEN 'FOREIGN TABLE'"
				+ " WHEN 'i' THEN 'INDEX' WHEN 'I' THEN 'PARTITIONED INDEX' WHEN 'c' THEN 'TYPE' END END";
	}

	@Override
	public ResultSet getTables(@Nullable String catalog, @Nullable String schemaPattern,
			@Nullable String tableNamePattern, String @Nullable [] types) throws SQLException {
		StringBuilder sql = new StringBuilder(GIVEN).append("SELECT * FROM (SELECT pg_catalog.current_database()")
			.append(" AS \"TABLE_CAT\", n.nspname AS \"TABLE_SCHEM\", c.relname AS \"TABLE_NAME\", ")
			.append(tableType())
			.append(" AS \"TABLE_TYPE\", pg_catalog.obj_description(c.oid, 'pg_class') AS \"REMARKS\",")
			.append(" NULL::text AS \"TYPE_CAT\", NULL::text AS \"TYPE_SCHEM\", NULL::text AS \"TYPE_NAME\",")
			.append(" NULL::text AS \"SELF_REFERENCING_COL_NAME\", NULL::text AS \"REF_GENERATION\"")
			.append(" FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace, p WHERE ")
			.append(CATALOG)
			.append(" AND (p.schem IS NULL OR n.nspname LIKE p.schem) AND (p.tab IS NULL OR c.relname LIKE p.tab)) t")
			.append(" WHERE \"TABLE_TYPE\" IS NOT NULL");
		@Nullable String[] parameters = new String[3 + (types != null ? types.length : 0)];
		parameters[0] = catalog;
		parameters[1] = schemaPattern;
		parameters[2] = tableNamePattern;
		if (types != null) {
			sql.append(" AND \"TABLE_TYPE\" IN (NULL");
			for (int i = 0; i < types.length; i++) {
				sql.append(", ?");
				parameters[3 + i] = types[i];
			}
			sql.append(')');
		}
		return query(sql.append(" ORDER BY 4, 1, 2, 3").toString(), parameters);
	}

	// The constant of Types a row t of pg_type is in the catalog: a domain and a
	// composite type are JDBC's user-defined ones, any other what a result set tells.
	private static String dataType() {
		StringBuilder constants = new StringBuilder("(ARRAY[");
		int[] arrays = TypeId.arrays();
		for (int i = 1; i < arrays.length; i += 2) {
			constants.append(i > 1 ? "," : "").append(TypeId.jdbc(arrays[i]));
		}
		return "CASE WHEN t.typtype = 'd' THEN " + Types.DISTINCT + " WHEN t.typtype = 'c' THEN " + Types.STRUCT
				+ " WHEN (SELECT e.typarray FROM pg_catalog.pg_type e WHERE e.oid = t.typelem) = t.oid THEN "
				+ Types.ARRAY + " ELSE coalesce(" + constants.append("])[").append(closeness()) + "], " + Types.OTHER
				+ ") END";
	}

	// The place of a row t of pg_type among the types the driver tells apart, NULL for
	// another.
	private static String closeness() {
		StringBuilder types = new StringBuilder("pg_catalog.array_position(ARRAY[");
		int[] arrays = TypeId.arrays();
		for (int i = 1; i < arrays.length; i += 2) {
			types.append(i > 1 ? "," : "").append(arrays[i]);
		}
		return types.append("]::oid[], t.oid)").toString();
	}

	// The digits after the point, null for a type that has none.
	private static @Nullable Integer digits(int type, int modifier) {
		return switch (TypeId.jdbc(type)) {
			case Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.NUMERIC, Types.REAL, Types.DOUBLE, Types.TIME,
					Types.TIMESTAMP ->
				PostgresResultSetMetaData.scale(type, modifier);
			default -> null;
		};
	}

	/**
	 * The columns of the tables, views and foreign tables. A domain's column is a
	 * {@link Types#DISTINCT} whose source is the domain's type; the size and the digits
	 * are what a result set of the column tells ({@link PostgresResultSetMetaData}).
	 */
	@Override
	public ResultSet getColumns(@Nullable String catalog, @Nullable String schemaPattern,
			@Nullable String tableNamePattern, @Nullable String columnNamePattern) throws SQLException {
		return columns("'r', 'p', 'v', 'm', 'f'", catalog, schemaPattern, tableNamePattern, columnNamePattern);
	}

	// The columns of the relations of some kinds.
	private ResultSet columns(String kinds, @Nullable String catalog, @Nullable String schemaPattern,
			@Nullable String tableNamePattern, @Nullable String columnNamePattern) throws SQLException {
		Rows columns = new Rows(
				new String[] { "TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "COLUMN_NAME", "DATA_TYPE", "TYPE_NAME",
						"COLUMN_SIZE", "BUFFER_LENGTH", "DECIMAL_DIGITS", "NUM_PREC_RADIX", "NULLABLE", "REMARKS",
						"COLUMN_DEF", "SQL_DATA_TYPE", "SQL_DATETIME_SUB", "CHAR_OCTET_LENGTH", "ORDINAL_POSITION",
						"IS_NULLABLE", "SCOPE_CATALOG", "SCOPE_SCHEMA", "SCOPE_TABLE", "SOURCE_DATA_TYPE",
						"IS_AUTOINCREMENT", "IS_GENERATEDCOLUMN" },
				new int[] { TypeId.TEXT, TypeId.TEXT, TypeId.TEXT, TypeId.TEXT, TypeId.INT4, TypeId.TEXT, TypeId.INT4,
						TypeId.INT4, TypeId.INT4, TypeId.INT4, TypeId.INT4, TypeId.TEXT, TypeId.TEXT, TypeId.INT4,
						TypeId.INT4, TypeId.INT4, TypeId.INT4, TypeId.TEXT, TypeId.TEXT, TypeId.TEXT, TypeId.TEXT,
						TypeId.INT2, TypeId.TEXT, TypeId.TEXT });
		// The rank counts every column of the table; the pattern of the column's name is
		// applied after it.
		String sql = GIVEN + COLUMN + " SELECT r.* FROM (SELECT pg_catalog.current_database(), n.nspname, c.relname,"
				+ " a.attname, " + dataType() + ", " + TypeId.sqlName() + ", t.typtype = 'd',"
				+ " CASE t.typtype WHEN 'd' THEN t.typbasetype ELSE t.oid END,"
				+ " CASE t.typtype WHEN 'd' THEN t.typtypmod ELSE a.atttypmod END,"
				+ " a.attnotnull OR (t.typtype = 'd' AND t.typnotnull),"
				+ " pg_catalog.col_description(c.oid, a.attnum), pg_catalog.pg_get_expr(d.adbin, d.adrelid),"
				+ " row_number() OVER (PARTITION BY c.oid ORDER BY a.attnum), a.attidentity <> '', a.attgenerated <> ''"
				+ " FROM pg_catalog.pg_attribute a JOIN pg_catalog.pg_class c ON c.oid = a.attrelid"
				+ " JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace"
				+ " JOIN pg_catalog.pg_type t ON t.oid = a.atttypid JOIN pg_catalog.pg_namespace tn ON tn.oid = t.typnamespace"
				+ " LEFT JOIN pg_catalog.pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum, p"
				+ " WHERE a.attnum > 0 AND NOT a.attisdropped AND c.relkind IN (" + kinds + ") AND " + CATALOG
				+ " AND (p.schem IS NULL OR n.nspname LIKE p.schem) AND (p.tab IS NULL OR c.relname LIKE p.tab)) r, q"
				+ " WHERE q.col IS NULL OR r.attname LIKE q.col ORDER BY 2, 3, 13";
		try (ResultSet rows = query(sql, catalog, schemaPattern, tableNamePattern, columnNamePattern)) {
			while (rows.next()) {
				boolean domain = rows.getBoolean(7);
				int type = (int) rows.getLong(8);
				int modifier = rows.getInt(9);
				int jdbc = TypeId.jdbc(type);
				Integer size = PostgresResultSetMetaData.precision(type, modifier);
				boolean characters = jdbc == Types.CHAR || jdbc == Types.VARCHAR || jdbc == Types.BINARY;
				boolean notNull = rows.getBoolean(10);
				String definition = rows.getString(12);
				boolean identity = rows.getBoolean(14);
				boolean generated = rows.getBoolean(15);
				boolean numbered = identity || (definition != null && definition.startsWith("nextval("));
				columns.add(rows.getString(1), rows.getString(2), rows.getString(3), rows.getString(4), rows.getInt(5),
						rows.getString(6), size, null, digits(type, modifier), 10,
						notNull ? columnNoNulls : columnNullable, rows.getString(11), definition, null, null,
						characters ? size : null, rows.getInt(13), notNull ? "NO" : "YES", null, null, null,
						domain ? this.connection.jdbc(type) : null, numbered ? "YES" : "NO", generated ? "YES" : "NO");
			}
		}
		return local(columns);
	}

	/** The columns of a table's primary key, by their names. */
	@Override
	public ResultSet getPrimaryKeys(@Nullable String catalog, @Nullable String schema, String table)
			throws SQLException {
		return query(GIVEN + "SELECT pg_catalog.current_database() AS \"TABLE_CAT\", n.nspname AS \"TABLE_SCHEM\","
				+ " c.relname AS \"TABLE_NAME\", a.attname AS \"COLUMN_NAME\", k.seq::int2 AS \"KEY_SEQ\","
				+ " o.conname AS \"PK_NAME\" FROM pg_catalog.pg_constraint o"
				+ " CROSS JOIN LATERAL unnest(o.conkey) WITH ORDINALITY AS k(attnum, seq)"
				+ " JOIN pg_catalog.pg_class c ON c.oid = o.conrelid JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace"
				+ " JOIN pg_catalog.pg_attribute a ON a.attrelid = o.conrelid AND a.attnum = k.attnum, p"
				+ " WHERE o.contype = 'p' AND " + CATALOG + " AND (p.schem IS NULL OR n.nspname = p.schem)"
				+ " AND (p.tab IS NULL OR c.relname = p.tab) ORDER BY 4", catalog, schema, table);
	}

	/** The columns the table's foreign keys refer to, by the table they are of. */
	@Override
	public ResultSet getImportedKeys(@Nullable String catalog, @Nullable String schema, String table)
			throws SQLException {
		return keys(null, null, null, catalog, schema, table, 1);
	}

	/** The foreign keys that refer to the table's columns, by the table they are of. */
	@Override
	public ResultSet getExportedKeys(@Nullable String catalog, @Nullable String schema, String table)
			throws SQLException {
		return keys(catalog, schema, table, null, null, null, 5);
	}

	@Override
	public ResultSet getCrossReference(@Nullable String parentCatalog, @Nullable String parentSchema,
			String parentTable, @Nullable String foreignCatalog, @Nullable String foreignSchema, String foreignTable)
			throws SQLException {
		return keys(parentCatalog, parentSchema, parentTable, foreignCatalog, foreignSchema, foreignTable, 5);
	}

	// The column pairs of the foreign keys from the foreign table to the parent one, a
	// table not named being any, ordered by the parent's columns (from 1) or the foreign
	// one's (from 5). A rule is one of the importedKey constants
	// (pg_constraint.confupdtype and confdeltype).
	private ResultSet keys(@Nullable String parentCatalog, @Nullable String parentSchema, @Nullable String parentTable,
			@Nullable String foreignCatalog, @Nullable String foreignSchema, @Nullable String foreignTable, int order)
			throws SQLException {
		String rule = " WHEN 'c' THEN " + importedKeyCascade + " WHEN 'n' THEN " + importedKeySetNull
				+ " WHEN 'd' THEN " + importedKeySetDefault + " WHEN 'r' THEN " + importedKeyRestrict + " ELSE "
				+ importedKeyNoAction + " END)::int2";
		return query("WITH p AS (SELECT ?::text AS cat, ?::text AS schem, ?::text AS tab),"
				+ " f AS (SELECT ?::text AS cat, ?::text AS schem, ?::text AS tab)"
				+ " SELECT pg_catalog.current_database() AS \"PKTABLE_CAT\", pn.nspname AS \"PKTABLE_SCHEM\","
				+ " pc.relname AS \"PKTABLE_NAME\", pa.attname AS \"PKCOLUMN_NAME\","
				+ " pg_catalog.current_database() AS \"FKTABLE_CAT\", fn.nspname AS \"FKTABLE_SCHEM\","
				+ " fc.relname AS \"FKTABLE_NAME\", fa.attname AS \"FKCOLUMN_NAME\", k.seq::int2 AS \"KEY_SEQ\","
				+ " (CASE o.confupdtype" + rule + " AS \"UPDATE_RULE\", (CASE o.confdeltype" + rule
				+ " AS \"DELETE_RULE\", o.conname AS \"FK_NAME\", x.relname AS \"PK_NAME\","
				+ " (CASE WHEN o.condeferred THEN " + importedKeyInitiallyDeferred + " WHEN o.condeferrable THEN "
				+ importedKeyInitiallyImmediate + " ELSE " + importedKeyNotDeferrable
				+ " END)::int2 AS \"DEFERRABILITY\"" + " FROM pg_catalog.pg_constraint o"
				+ " CROSS JOIN LATERAL unnest(o.confkey, o.conkey) WITH ORDINALITY AS k(pk, fk, seq)"
				+ " JOIN pg_catalog.pg_class pc ON pc.oid = o.confrelid"
				+ " JOIN pg_catalog.pg_namespace pn ON pn.oid = pc.relnamespace"
				+ " JOIN pg_catalog.pg_attribute pa ON pa.attrelid = o.confrelid AND pa.attnum = k.pk"
				+ " JOIN pg_catalog.pg_class fc ON fc.oid = o.conrelid"
				+ " JOIN pg_catalog.pg_namespace fn ON fn.oid = fc.relnamespace"
				+ " JOIN pg_catalog.pg_attribute fa ON fa.attrelid = o.conrelid AND fa.attnum = k.fk"
				+ " LEFT JOIN pg_catalog.pg_class x ON x.oid = o.conindid, p, f" + " WHERE o.contype = 'f' AND "
				+ CATALOG + " AND (f.cat IS NULL OR f.cat = pg_catalog.current_database())"
				+ " AND (p.schem IS NULL OR pn.nspname = p.schem) AND (p.tab IS NULL OR pc.relname = p.tab)"
				+ " AND (f.schem IS NULL OR fn.nspname = f.schem) AND (f.tab IS NULL OR fc.relname = f.tab)"
				+ " ORDER BY " + order + ", " + (order + 1) + ", " + (order + 2) + ", 9", parentCatalog, parentSchema,
				parentTable, foreignCatalog, foreignSchema, foreignTable);
	}

	/**
	 * A table's indexes, a row a key column (or expression). An index of the hash method
	 * is {@link #tableIndexHashed}, any other {@link #tableIndexOther}; no row of
	 * {@link #tableIndexStatistic} is answered. The cardinality is the server's estimate
	 * of the index's rows ({@code pg_class.reltuples}), whatever {@code approximate}
	 * asks.
	 */
	@Override
	public ResultSet getIndexInfo(@Nullable String catalog, @Nullable String schema, String table, boolean unique,
			boolean approximate) throws SQLException {
		return query(GIVEN + ", u AS (SELECT ?::boolean AS uniq) SELECT pg_catalog.current_database() AS \"TABLE_CAT\","
				+ " n.nspname AS \"TABLE_SCHEM\", c.relname AS \"TABLE_NAME\", NOT i.indisunique AS \"NON_UNIQUE\","
				+ " NULL::text AS \"INDEX_QUALIFIER\", x.relname AS \"INDEX_NAME\", (CASE m.amname WHEN 'hash' THEN "
				+ tableIndexHashed + " ELSE " + tableIndexOther + " END)::int2 AS \"TYPE\","
				+ " k.k::int2 AS \"ORDINAL_POSITION\", pg_catalog.pg_get_indexdef(x.oid, k.k, true) AS \"COLUMN_NAME\","
				+ " CASE WHEN pg_catalog.pg_index_column_has_property(x.oid, k.k, 'desc') THEN 'D'"
				+ " WHEN pg_catalog.pg_index_column_has_property(x.oid, k.k, 'asc') THEN 'A' END AS \"ASC_OR_DESC\","
				+ " greatest(x.reltuples, 0)::int8 AS \"CARDINALITY\", x.relpages::int8 AS \"PAGES\","
				+ " pg_catalog.pg_get_expr(i.indpred, i.indrelid) AS \"FILTER_CONDITION\""
				+ " FROM pg_catalog.pg_index i JOIN pg_catalog.pg_class c ON c.oid = i.indrelid"
				+ " JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace JOIN pg_catalog.pg_class x ON x.oid = i.indexrelid"
				+ " JOIN pg_catalog.pg_am m ON m.oid = x.relam"
				+ " CROSS JOIN LATERAL generate_series(1, i.indnkeyatts) AS k(k), p, u WHERE " + CATALOG
				+ " AND (p.schem IS NULL OR n.nspname = p.schem) AND (p.tab IS NULL OR c.relname = p.tab)"
				+ " AND (i.indisunique OR NOT u.uniq) ORDER BY 4, 7, 6, 8", catalog, schema, table,
				Boolean.toString(unique));
	}

	/** The columns of a table's primary key. */
	@Override
	public ResultSet getBestRowIdentifier(@Nullable String catalog, @Nullable String schema, String table, int scope,
			boolean nullable) throws SQLException {
		Rows columns = new Rows(
				new String[] { "SCOPE", "COLUMN_NAME", "DATA_TYPE", "TYPE_NAME", "COLUMN_SIZE", "BUFFER_LENGTH",
						"DECIMAL_DIGITS", "PSEUDO_COLUMN" },
				new int[] { TypeId.INT2, TypeId.TEXT, TypeId.INT4, TypeId.TEXT, TypeId.INT4, TypeId.INT4, TypeId.INT2,
						TypeId.INT2 });
		try (ResultSet rows = query(GIVEN + "SELECT a.attname, " + dataType() + ", " + TypeId.sqlName()
				+ ", CASE t.typtype WHEN 'd' THEN t.typbasetype ELSE t.oid END,"
				+ " CASE t.typtype WHEN 'd' THEN t.typtypmod ELSE a.atttypmod END FROM pg_catalog.pg_constraint o"
				+ " JOIN pg_catalog.pg_class c ON c.oid = o.conrelid JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace"
				+ " JOIN pg_catalog.pg_attribute a ON a.attrelid = o.conrelid AND a.attnum = ANY (o.conkey)"
				+ " JOIN pg_catalog.pg_type t ON t.oid = a.atttypid"
				+ " JOIN pg_catalog.pg_namespace tn ON tn.oid = t.typnamespace, p WHERE o.contype = 'p' AND " + CATALOG
				+ " AND (p.schem IS NULL OR n.nspname = p.schem) AND c.relname = p.tab ORDER BY n.nspname, a.attnum",
				catalog, schema, table)) {
			while (rows.next()) {
				int type = (int) rows.getLong(4);
				int modifier = rows.getInt(5);
				columns.add(scope, rows.getString(1), rows.getInt(2), rows.getString(3),
						PostgresResultSetMetaData.precision(type, modifier), null, digits(type, modifier),
						bestRowNotPseudo);
			}
		}
		return local(columns);
	}

	// The columns every table has without declaring them (PostgreSQL documentation,
	// "System Columns").
	private static final String SYSTEM_COLUMNS = " FROM pg_catalog.pg_attribute a"
			+ " JOIN pg_catalog.pg_class c ON c.oid = a.attrelid JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace"
			+ " JOIN pg_catalog.pg_type t ON t.oid = a.atttypid JOIN pg_catalog.pg_namespace tn ON tn.oid = t.typnamespace, p, q"
			+ " WHERE a.attnum < 0 AND c.relkind IN ('r', 'p', 'm', 'f') AND " + CATALOG;

	/** The place of a row's version: an update writes another version elsewhere. */
	@Override
	public ResultSet getVersionColumns(@Nullable String catalog, @Nullable String schema, String table)
			throws SQLException {
		return query(GIVEN + COLUMN + " SELECT NULL::int2 AS \"SCOPE\", a.attname AS \"COLUMN_NAME\", " + dataType()
				+ " AS \"DATA_TYPE\", " + TypeId.sqlName() + " AS \"TYPE_NAME\", NULL::int4 AS \"COLUMN_SIZE\","
				+ " a.attlen::int4 AS \"BUFFER_LENGTH\", NULL::int2 AS \"DECIMAL_DIGITS\", " + versionColumnPseudo
				+ "::int2 AS \"PSEUDO_COLUMN\"" + SYSTEM_COLUMNS + " AND (p.schem IS NULL OR n.nspname = p.schem)"
				+ " AND c.relname = p.tab AND a.attname = q.col", catalog, schema, table, "ctid");
	}

	@Override
	public ResultSet getPseudoColumns(@Nullable String catalog, @Nullable String schemaPattern,
			@Nullable String tableNamePattern, @Nullable String columnNamePattern) throws SQLException {
		return query(GIVEN + COLUMN + " SELECT pg_catalog.current_database() AS \"TABLE_CAT\","
				+ " n.nspname AS \"TABLE_SCHEM\", c.relname AS \"TABLE_NAME\", a.attname AS \"COLUMN_NAME\", "
				+ dataType() + " AS \"DATA_TYPE\", NULL::int4 AS \"COLUMN_SIZE\", NULL::int4 AS \"DECIMAL_DIGITS\","
				+ " 10 AS \"NUM_PREC_RADIX\", 'NO_USAGE_RESTRICTIONS' AS \"COLUMN_USAGE\", NULL::text AS \"REMARKS\","
				+ " NULL::int4 AS \"CHAR_OCTET_LENGTH\", 'NO' AS \"IS_NULLABLE\"" + SYSTEM_COLUMNS
				+ " AND (p.schem IS NULL OR n.nspname LIKE p.schem) AND (p.tab IS NULL OR c.relname LIKE p.tab)"
				+ " AND (q.col IS NULL OR a.attname LIKE q.col) ORDER BY 2, 3, 4", catalog, schemaPattern,
				tableNamePattern, columnNamePattern);
	}

	// The privileges (PostgreSQL documentation, "Privileges"): an owner always may grant,
	// and 0 is everyone.
	private static final String PRIVILEGE = " pg_catalog.pg_get_userbyid(x.grantor) AS \"GRANTOR\","
			+ " CASE x.grantee WHEN 0 THEN 'PUBLIC' ELSE pg_catalog.pg_get_userbyid(x.grantee)::text END AS \"GRANTEE\","
			+ " x.privilege_type AS \"PRIVILEGE\","
			+ " CASE WHEN x.is_grantable OR x.grantee = c.relowner THEN 'YES' ELSE 'NO' END AS \"IS_GRANTABLE\"";

	// What was granted on a table, or what its owner has where nothing was.
	private static final String GRANTED = "pg_catalog.aclexplode(coalesce(c.relacl, pg_catalog.acldefault('r', c.relowner)))";

	@Override
	public ResultSet getTablePrivileges(@Nullable String catalog, @Nullable String schemaPattern,
			@Nullable String tableNamePattern) throws SQLException {
		return query(GIVEN + "SELECT pg_catalog.current_database() AS \"TABLE_CAT\", n.nspname AS \"TABLE_SCHEM\","
				+ " c.relname AS \"TABLE_NAME\"," + PRIVILEGE
				+ " FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace"
				+ " CROSS JOIN LATERAL " + GRANTED + " x, p WHERE c.relkind IN ('r', 'p', 'v', 'm', 'f') AND " + CATALOG
				+ " AND (p.schem IS NULL OR n.nspname LIKE p.schem) AND (p.tab IS NULL OR c.relname LIKE p.tab)"
				+ " ORDER BY 2, 3, 6, 5", catalog, schemaPattern, tableNamePattern);
	}

	/**
	 * What was granted on the columns, and of what was granted on the table the
	 * privileges a column can have.
	 */
	@Override
	public ResultSet getColumnPrivileges(@Nullable String catalog, @Nullable String schema, String table,
			@Nullable String columnNamePattern) throws SQLException {
		return query(GIVEN + COLUMN + " SELECT pg_catalog.current_database() AS \"TABLE_CAT\","
				+ " n.nspname AS \"TABLE_SCHEM\", c.relname AS \"TABLE_NAME\", a.attname AS \"COLUMN_NAME\","
				+ PRIVILEGE + " FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace"
				+ " JOIN pg_catalog.pg_attribute a ON a.attrelid = c.oid CROSS JOIN LATERAL (SELECT * FROM " + GRANTED
				+ " UNION SELECT * FROM pg_catalog.aclexplode(a.attacl)) x, p, q WHERE a.attnum > 0 AND NOT a.attisdropped"
				+ " AND c.relkind IN ('r', 'p', 'v', 'm', 'f')"
				+ " AND x.privilege_type IN ('SELECT', 'INSERT', 'UPDATE', 'REFERENCES') AND " + CATALOG
				+ " AND (p.schem IS NULL OR n.nspname = p.schem) AND c.relname = p.tab"
				+ " AND (q.col IS NULL OR a.attname LIKE q.col) ORDER BY 2, 4, 7, 6", catalog, schema, table,
				columnNamePattern);
	}

	/**
	 * The tables each table inherits from, a partition from the table it is a part of.
	 */
	@Override
	public ResultSet getSuperTables(@Nullable String catalog, @Nullable String schemaPattern,
			@Nullable String tableNamePattern) throws SQLException {
		return query(GIVEN + "SELECT pg_catalog.current_database() AS \"TABLE_CAT\", n.nspname AS \"TABLE_SCHEM\","
				+ " c.relname AS \"TABLE_NAME\", s.relname AS \"SUPERTABLE_NAME\" FROM pg_catalog.pg_inherits i"
				+ " JOIN pg_catalog.pg_class c ON c.oid = i.inhrelid JOIN pg_catalog.pg_class s ON s.oid = i.inhparent"
				+ " JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace, p WHERE c.relkind IN ('r', 'p', 'f') AND "
				+ CATALOG
				+ " AND (p.schem IS NULL OR n.nspname LIKE p.schem) AND (p.tab IS NULL OR c.relname LIKE p.tab)"
				+ " ORDER BY 2, 3, i.inhseqno", catalog, schemaPattern, tableNamePattern);
	}

	// Functions and procedures. What calls one by its parameters is its oid: the name
	// that is its own in the schema ends with it.

	private static final String SPECIFIC_NAME = "f.proname || '_' || f.oid";

	// The functions of a kind (pg_proc.prokind), those of the given names.
	private static String functions(String kind) {
		return " FROM pg_catalog.pg_proc f JOIN pg_catalog.pg_namespace n ON n.oid = f.pronamespace"
				+ " JOIN pg_catalog.pg_type r ON r.oid = f.prorettype, p WHERE f.prokind = '" + kind + "' AND "
				+ CATALOG + " AND (p.schem IS NULL OR n.nspname LIKE p.schem)"
				+ " AND (p.tab IS NULL OR f.proname LIKE p.tab)";
	}

	/** The procedures, none of which returns a value: it has output parameters. */
	@Override
	public ResultSet getProcedures(@Nullable String catalog, @Nullable String schemaPattern,
			@Nullable String procedureNamePattern) throws SQLException {
		return query(
				GIVEN + "SELECT pg_catalog.current_database() AS \"PROCEDURE_CAT\", n.nspname AS \"PROCEDURE_SCHEM\","
						+ " f.proname AS \"PROCEDURE_NAME\", NULL, NULL, NULL,"
						+ " pg_catalog.obj_description(f.oid, 'pg_proc') AS \"REMARKS\", " + procedureNoResult
						+ "::int2 AS \"PROCEDURE_TYPE\", " + SPECIFIC_NAME + " AS \"SPECIFIC_NAME\"" + functions("p")
						+ " ORDER BY 2, 3, 9",
				catalog, schemaPattern, procedureNamePattern);
	}

	/** The functions, but the aggregates and the window functions. */
	@Override
	public ResultSet getFunctions(@Nullable String catalog, @Nullable String schemaPattern,
			@Nullable String functionNamePattern) throws SQLException {
		return query(GIVEN
				+ "SELECT pg_catalog.current_database() AS \"FUNCTION_CAT\", n.nspname AS \"FUNCTION_SCHEM\","
				+ " f.proname AS \"FUNCTION_NAME\", pg_catalog.obj_description(f.oid, 'pg_proc') AS \"REMARKS\","
				+ " (CASE WHEN f.proretset THEN " + functionReturnsTable + " ELSE " + functionNoTable
				+ " END)::int2 AS \"FUNCTION_TYPE\", " + SPECIFIC_NAME + " AS \"SPECIFIC_NAME\"" + functions("f")
				+ " ORDER BY 2, 3, 6", catalog, schemaPattern, functionNamePattern);
	}

	@Override
	public ResultSet getProcedureColumns(@Nullable String catalog, @Nullable String schemaPattern,
			@Nullable String procedureNamePattern, @Nullable String columnNamePattern) throws SQLException {
		return query(parameters("PROCEDURE", "p", procedureColumnInOut, procedureColumnOut, procedureColumnReturn,
				procedureColumnResult,
				"NULL::text AS \"COLUMN_DEF\", NULL::int4 AS \"SQL_DATA_TYPE\", NULL::int4 AS \"SQL_DATETIME_SUB\", "),
				catalog, schemaPattern, procedureNamePattern, columnNamePattern);
	}

	@Override
	public ResultSet getFunctionColumns(@Nullable String catalog, @Nullable String schemaPattern,
			@Nullable String functionNamePattern, @Nullable String columnNamePattern) throws SQLException {
		return query(parameters("FUNCTION", "f", functionColumnInOut, functionColumnOut, functionReturn,
				functionColumnResult, ""), catalog, schemaPattern, functionNamePattern, columnNamePattern);
	}

	// The query of what the functions of a kind take and answer, each part in its order:
	// the value returned, which one with output parameters or a table of its own columns
	// does not have beside them (pg_proc.proargmodes), the parameters, and the columns of
	// the rows returned.
	private static String parameters(String label, String kind, int inOut, int out, int returned, int column,
			String more) {
		return GIVEN + COLUMN + ", f AS (SELECT f.*, n.nspname, " + SPECIFIC_NAME + " AS specific,"
				+ " r.typrelid AS row, coalesce(f.proargmodes && '{o,b,t}', false) AS told" + functions(kind)
				+ ") SELECT pg_catalog.current_database() AS \"" + label + "_CAT\", f.nspname AS \"" + label
				+ "_SCHEM\", f.proname AS \"" + label
				+ "_NAME\", a.name AS \"COLUMN_NAME\", a.kind::int2 AS \"COLUMN_TYPE\", " + dataType()
				+ " AS \"DATA_TYPE\", " + TypeId.sqlName() + " AS \"TYPE_NAME\", NULL::int4 AS \"PRECISION\","
				+ " NULL::int4 AS \"LENGTH\", NULL::int2 AS \"SCALE\", NULL::int2 AS \"RADIX\", "
				+ procedureNullableUnknown + "::int2 AS \"NULLABLE\", NULL::text AS \"REMARKS\", " + more
				+ "NULL::int4 AS \"CHAR_OCTET_LENGTH\", a.place::int4 AS \"ORDINAL_POSITION\", '' AS \"IS_NULLABLE\","
				+ " f.specific AS \"SPECIFIC_NAME\" FROM f CROSS JOIN LATERAL (SELECT 0 AS part, 0 AS place,"
				+ " 'returnValue' AS name, f.prorettype AS type, " + returned + " AS kind"
				+ " WHERE NOT f.told AND NOT (f.proretset AND f.row <> 0) AND f.prorettype <> 'pg_catalog.void'::regtype"
				+ " UNION ALL SELECT CASE x.mode WHEN 't' THEN 2 ELSE 1 END,"
				+ " row_number() OVER (PARTITION BY x.mode IS NOT DISTINCT FROM 't' ORDER BY x.i),"
				+ " coalesce(nullif(x.name, ''), '$' || x.i), x.type, CASE x.mode WHEN 'b' THEN " + inOut
				+ " WHEN 'o' THEN " + out + " WHEN 't' THEN " + column + " ELSE " + procedureColumnIn
				+ " END FROM unnest(coalesce(f.proallargtypes, f.proargtypes::oid[]), f.proargmodes, f.proargnames)"
				+ " WITH ORDINALITY AS x(type, mode, name, i) UNION ALL SELECT 2, row_number() OVER (ORDER BY a.attnum),"
				+ " a.attname, a.atttypid, " + column
				+ " FROM pg_catalog.pg_attribute a WHERE NOT f.told AND f.proretset"
				+ " AND a.attrelid = f.row AND a.attnum > 0 AND NOT a.attisdropped) a"
				+ " JOIN pg_catalog.pg_type t ON t.oid = a.type JOIN pg_catalog.pg_namespace tn ON tn.oid = t.typnamespace, q"
				+ " WHERE q.col IS NULL OR a.name LIKE q.col ORDER BY f.nspname, f.proname, f.specific, a.part, a.place";
	}

	// Types.

	/**
	 * The types a value can be of, those of a constant of {@link Types} by how close they
	 * are to it, and the ones a program makes (domains and composite types,
	 * {@link #getUDTs}) in a row for each of the two.
	 */
	@Override
	public ResultSet getTypeInfo() throws SQLException {
		Rows types = new Rows(
				new String[] { "TYPE_NAME", "DATA_TYPE", "PRECISION", "LITERAL_PREFIX", "LITERAL_SUFFIX",
						"CREATE_PARAMS", "NULLABLE", "CASE_SENSITIVE", "SEARCHABLE", "UNSIGNED_ATTRIBUTE",
						"FIXED_PREC_SCALE", "AUTO_INCREMENT", "LOCAL_TYPE_NAME", "MINIMUM_SCALE", "MAXIMUM_SCALE",
						"SQL_DATA_TYPE", "SQL_DATETIME_SUB", "NUM_PREC_RADIX" },
				new int[] { TypeId.TEXT, TypeId.INT4, TypeId.INT4, TypeId.TEXT, TypeId.TEXT, TypeId.TEXT, TypeId.INT2,
						TypeId.BOOL, TypeId.INT2, TypeId.BOOL, TypeId.BOOL, TypeId.BOOL, TypeId.TEXT, TypeId.INT2,
						TypeId.INT2, TypeId.INT4, TypeId.INT4, TypeId.INT4 });
		// The serial of an integer ("Serial Types") is next to it.
		String sql = "WITH t AS (SELECT t.oid, " + TypeId.sqlName() + " AS name, " + dataType() + " AS constant, "
				+ closeness()
				+ " AS near FROM pg_catalog.pg_type t JOIN pg_catalog.pg_namespace tn ON tn.oid = t.typnamespace"
				+ " LEFT JOIN pg_catalog.pg_type e ON e.oid = t.typelem WHERE t.typtype IN ('b', 'e', 'r', 'm')"
				+ " AND (e.oid IS NULL OR e.typtype IN ('b', 'e', 'r', 'm'))) SELECT t.*, false FROM t UNION ALL SELECT oid,"
				+ " CASE oid WHEN 20 THEN 'bigserial' WHEN 21 THEN 'smallserial' ELSE 'serial' END, constant, near, true"
				+ " FROM t WHERE oid IN (20, 21, 23) UNION ALL VALUES (0, 'DISTINCT', " + Types.DISTINCT
				+ ", 0, false), (0, 'STRUCT', " + Types.STRUCT + ", 0, false) ORDER BY 3, 4, 5, 2";
		try (ResultSet rows = query(sql)) {
			while (rows.next()) {
				int type = (int) rows.getLong(1);
				String name = rows.getString(2);
				boolean signed = PostgresResultSetMetaData.signed(type);
				// "Numeric Types", "Character Types": what a declaration may ask for.
				Integer size = switch (type) {
					case TypeId.NUMERIC -> 1000;
					case TypeId.BPCHAR, TypeId.VARCHAR -> 10485760;
					default -> TypeId.jdbc(type) == Types.OTHER ? null : PostgresResultSetMetaData.precision(type, -1);
				};
				String quote = signed || type == TypeId.OID ? null : "'";
				types.add(name, rows.getInt(3), size, quote, quote, null, typeNullable,
						PostgresResultSetMetaData.caseSensitive(type), typeSearchable, !signed, "money".equals(name),
						rows.getBoolean(5), null, 0,
						type == TypeId.NUMERIC ? 1000 : PostgresResultSetMetaData.scale(type, -1), null, null, 10);
			}
		}
		return local(types);
	}

	/**
	 * The domains ({@link Types#DISTINCT}) and the composite types
	 * ({@link Types#STRUCT}), a table's row among these.
	 */
	@Override
	public ResultSet getUDTs(@Nullable String catalog, @Nullable String schemaPattern, @Nullable String typeNamePattern,
			int @Nullable [] types) throws SQLException {
		if (typeNamePattern != null && typeNamePattern.indexOf('.') >= 0) {
			int dot = typeNamePattern.lastIndexOf('.');
			catalog = null;
			schemaPattern = typeNamePattern.substring(typeNamePattern.lastIndexOf('.', dot - 1) + 1, dot);
			typeNamePattern = typeNamePattern.substring(dot + 1);
		}
		StringBuilder sql = new StringBuilder(GIVEN)
			.append("SELECT * FROM (SELECT pg_catalog.current_database() AS \"TYPE_CAT\", n.nspname AS \"TYPE_SCHEM\",")
			.append(" u.typname AS \"TYPE_NAME\", NULL::text AS \"CLASS_NAME\", CASE u.typtype WHEN 'd' THEN ")
			.append(Types.DISTINCT)
			.append(" ELSE ")
			.append(Types.STRUCT)
			.append(" END AS \"DATA_TYPE\", pg_catalog.obj_description(u.oid, 'pg_type') AS \"REMARKS\", (SELECT ")
			.append(dataType())
			.append(" FROM pg_catalog.pg_type t WHERE t.oid = u.typbasetype)::int2 AS \"BASE_TYPE\"")
			.append(" FROM pg_catalog.pg_type u JOIN pg_catalog.pg_namespace n ON n.oid = u.typnamespace, p")
			.append(" WHERE u.typtype IN ('c', 'd') AND ")
			.append(CATALOG)
			.append(" AND (p.schem IS NULL OR n.nspname LIKE p.schem) AND (p.tab IS NULL OR u.typname LIKE p.tab)) u");
		if (types != null) {
			sql.append(" WHERE \"DATA_TYPE\" IN (NULL");
			for (int type : types) {
				sql.append(", ").append(type);
			}
			sql.append(')');
		}
		return query(sql.append(" ORDER BY 5, 1, 2, 3").toString(), catalog, schemaPattern, typeNamePattern);
	}

	/** The columns of the composite types of {@link #getUDTs}. */
	@Override
	public ResultSet getAttributes(@Nullable String catalog, @Nullable String schemaPattern,
			@Nullable String typeNamePattern, @Nullable String attributeNamePattern) throws SQLException {
		Rows attributes = new Rows(
				new String[] { "TYPE_CAT", "TYPE_SCHEM", "TYPE_NAME", "ATTR_NAME", "DATA_TYPE", "ATTR_TYPE_NAME",
						"ATTR_SIZE", "DECIMAL_DIGITS", "NUM_PREC_RADIX", "NULLABLE", "REMARKS", "ATTR_DEF",
						"SQL_DATA_TYPE", "SQL_DATETIME_SUB", "CHAR_OCTET_LENGTH", "ORDINAL_POSITION", "IS_NULLABLE",
						"SCOPE_CATALOG", "SCOPE_SCHEMA", "SCOPE_TABLE", "SOURCE_DATA_TYPE" },
				new int[] { TypeId.TEXT, TypeId.TEXT, TypeId.TEXT, TypeId.TEXT, TypeId.INT4, TypeId.TEXT, TypeId.INT4,
						TypeId.INT4, TypeId.INT4, TypeId.INT4, TypeId.TEXT, TypeId.TEXT, TypeId.INT4, TypeId.INT4,
						TypeId.INT4, TypeId.INT4, TypeId.TEXT, TypeId.TEXT, TypeId.TEXT, TypeId.TEXT, TypeId.INT2 });
		try (ResultSet columns = columns("'c', 'r', 'p', 'v', 'm', 'f'", catalog, schemaPattern, typeNamePattern,
				attributeNamePattern)) {
			while (columns.next()) {
				@Nullable Object[] row = new Object[21];
				for (int i = 0; i < row.length; i++) {
					// Those of getColumns but BUFFER_LENGTH, which is its eighth.
					row[i] = columns.getString(i < 7 ? i + 1 : i + 2);
				}
				attributes.add(row);
			}
		}
		return local(attributes);
	}

	/** No type is a type's super type. */
	@Override
	public ResultSet getSuperTypes(@Nullable String catalog, @Nullable String schemaPattern,
			@Nullable String typeNamePattern) throws SQLException {
		return local(new Rows(
				new String[] { "TYPE_CAT", "TYPE_SCHEM", "TYPE_NAME", "SUPERTYPE_CAT", "SUPERTYPE_SCHEM",
						"SUPERTYPE_NAME" },
				new int[] { TypeId.TEXT, TypeId.TEXT, TypeId.TEXT, TypeId.TEXT, TypeId.TEXT, TypeId.TEXT }));
	}

	// A query of the catalog, each parameter text; its result set walks both ways and
	// closes its statement.
	private ResultSet query(String sql, @Nullable String... parameters) throws SQLException {
		PreparedStatement statement = this.connection.prepareStatement(sql, ResultSet.TYPE_SCROLL_INSENSITIVE,
				ResultSet.CONCUR_READ_ONLY);
		for (int i = 0; i < parameters.length; i++) {
			statement.setString(i + 1, parameters[i]);
		}
		statement.closeOnCompletion();
		return statement.executeQuery();
	}

	private ResultSet local(Rows rows) {
		return new PostgresResultSet(null, this.connection, rows.result(), ResultSet.TYPE_SCROLL_INSENSITIVE);
	}

}
