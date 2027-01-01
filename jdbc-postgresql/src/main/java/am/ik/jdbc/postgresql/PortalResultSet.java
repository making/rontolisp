package am.ik.jdbc.postgresql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.util.ArrayList;
import java.util.List;

/**
 * Rows read in pieces: they are a portal's, which the server holds suspended between two
 * (PostgreSQL documentation, "Extended Query") until its rows end, the result set is
 * closed or the transaction ends. One piece is held at a time.
 */
final class PortalResultSet extends PostgresResultSet {

	private final PostgresStatement statement;

	private final Session session;

	private final String portal;

	// The transactions ended before the portal's.
	private final int ended;

	// The most rows to answer in all, 0 for no such limit.
	private final int max;

	private int size;

	// Whether the server holds the portal, with rows not read yet.
	private boolean suspended;

	// The rows read before the first of those held.
	private int before;

	/** The rows of the statement's first result, the first piece of the portal's. */
	PortalResultSet(PostgresStatement statement, Session session, String portal, boolean suspended)
			throws SQLException {
		super(statement, statement.connection, statement.results.get(0), ResultSet.TYPE_FORWARD_ONLY);
		this.statement = statement;
		this.session = session;
		this.portal = portal;
		this.suspended = suspended;
		this.ended = statement.connection.ended;
		this.max = statement.maxRows();
		this.size = statement.getFetchSize();
	}

	/** The rows to ask for after some were read: a piece, or what is left of the most. */
	static int asked(int size, int max, int read) {
		return max == 0 ? size : size == 0 ? max - read : Math.min(size, max - read);
	}

	/**
	 * Asks a portal for its next rows.
	 * @param asked how many at most, 0 for all
	 * @return whether the portal may have more
	 */
	static boolean read(PostgresStatement statement, Session session, String portal, int asked, List<Result> into)
			throws SQLException {
		session.execute(portal, true, asked);
		session.sync();
		try {
			session.run(into, 0, statement.timeoutSeconds() > 0);
		}
		finally {
			SQLWarning warnings = session.takeWarnings();
			if (warnings != null) {
				statement.warnings(warnings);
			}
		}
		if (asked > 0 && !into.isEmpty() && into.get(0).rows.size() == asked) {
			return true;
		}
		session.close(portal);
		return false;
	}

	// Whether the transaction of the portal is open still.
	private boolean held() {
		return this.session.inTransaction() && this.statement.connection.ended == this.ended;
	}

	// With the cursor on the last row held, reads the next piece behind that row.
	private void fetch() throws SQLException {
		int read = this.before + this.rows.size();
		if (!this.suspended || this.at < this.rows.size() - 1 || this.max > 0 && read >= this.max) {
			return;
		}
		List<Result> piece = new ArrayList<>();
		synchronized (this.session) {
			if (!held()) {
				throw new SQLException("The rows to come ended with the transaction", "34000");
			}
			this.session.limit(this.statement.timeoutSeconds() * 1000);
			this.suspended = read(this.statement, this.session, this.portal, asked(this.size, this.max, read), piece);
		}
		byte[] row = this.rows.get(this.at);
		this.before += this.at;
		this.rows.clear();
		this.rows.add(row);
		this.rows.addAll(piece.get(0).rows);
		this.at = 0;
	}

	@Override
	public boolean next() throws SQLException {
		fetch();
		return super.next();
	}

	@Override
	public boolean isFirst() throws SQLException {
		return super.isFirst() && this.before == 0;
	}

	@Override
	public boolean isLast() throws SQLException {
		fetch();
		return super.isLast();
	}

	@Override
	public int getRow() throws SQLException {
		int row = super.getRow();
		return row == 0 ? 0 : this.before + row;
	}

	@Override
	public int getFetchSize() throws SQLException {
		open();
		return this.size;
	}

	/** The most rows of the pieces to come, 0 for one piece of them all. */
	@Override
	public void setFetchSize(int rows) throws SQLException {
		open();
		if (rows < 0) {
			throw new SQLException("The rows to fetch cannot be negative: " + rows, "22023");
		}
		this.size = rows;
	}

	@Override
	public int getHoldability() throws SQLException {
		open();
		return ResultSet.CLOSE_CURSORS_AT_COMMIT;
	}

	@Override
	public void close() throws SQLException {
		if (this.suspended) {
			this.suspended = false;
			synchronized (this.session) {
				if (held()) {
					this.session.close(this.portal);
				}
			}
		}
		super.close();
	}

}
