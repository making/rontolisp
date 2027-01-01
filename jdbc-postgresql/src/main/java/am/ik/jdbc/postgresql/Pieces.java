package am.ik.jdbc.postgresql;

import java.sql.SQLException;

import org.jspecify.annotations.Nullable;

/**
 * The run of a statement whose rows are read in pieces. Made by {@code setFetchSize}
 * alone, so a program that sets no fetch size holds nothing of it.
 */
final class Pieces {

	private final PostgresStatement statement;

	Pieces(PostgresStatement statement) {
		this.statement = statement;
	}

	/**
	 * Whether the rows of a statement run now are read in pieces: a transaction is what
	 * holds a portal between two, and a portal is made of one command.
	 */
	boolean takes(Sql sql) throws SQLException {
		return !this.statement.connection.getAutoCommit() && sql.single() && !sql.command.equals("COPY");
	}

	boolean takes(String sql) throws SQLException {
		return takes(Sql.parse(sql, false));
	}

	/**
	 * Runs the statement up to the end of its first piece.
	 * @return whether it answers rows
	 */
	boolean run(String sql, int[] types, @Nullable String[] values) throws SQLException {
		Session session = this.statement.connection.session();
		String portal = session.portal();
		int asked = PortalResultSet.asked(this.statement.getFetchSize(), this.statement.maxRows(), 0);
		boolean suspended;
		synchronized (session) {
			this.statement.ahead(session);
			session.parse(sql, types);
			session.bind(portal, values);
			suspended = PortalResultSet.read(this.statement, session, portal, asked, this.statement.results);
		}
		boolean rows = this.statement.settle(false);
		if (rows) {
			this.statement.rows(new PortalResultSet(this.statement, session, portal, suspended));
		}
		return rows;
	}

}
