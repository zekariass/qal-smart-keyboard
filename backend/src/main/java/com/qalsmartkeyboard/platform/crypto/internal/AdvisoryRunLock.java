package com.qalsmartkeyboard.platform.crypto.internal;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

import javax.sql.DataSource;

/**
 * {@link KekRewrapJob.RunLock} as a session-level PostgreSQL advisory lock on a connection of its own, held for the
 * whole run (the run itself uses other connections for its short row transactions). PostgreSQL releases it when the
 * session ends, so a crashed instance never leaves it behind. The connection is idle in autocommit mode meanwhile, not
 * idle in a transaction.
 */
final class AdvisoryRunLock implements KekRewrapJob.RunLock {

	static final String LOCK_NAME = "qal.crypto.kek-rewrap";

	private final DataSource dataSource;

	AdvisoryRunLock(DataSource dataSource) {
		this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
	}

	@Override
	public boolean tryRun(Runnable body) {
		try (Connection connection = dataSource.getConnection()) {
			connection.setAutoCommit(true);
			if (!call(connection, "SELECT pg_try_advisory_lock(hashtextextended(?, 0))")) {
				return false;
			}
			try {
				body.run();
			}
			finally {
				call(connection, "SELECT pg_advisory_unlock(hashtextextended(?, 0))");
			}
			return true;
		}
		catch (SQLException e) {
			throw new IllegalStateException("KEK re-wrap lock: database error (" + e.getSQLState() + ")");
		}
	}

	@Override
	public boolean isHeld() {
		try (Connection connection = dataSource.getConnection()) {
			connection.setAutoCommit(true);
			if (!call(connection, "SELECT pg_try_advisory_lock(hashtextextended(?, 0))")) {
				return true;
			}
			call(connection, "SELECT pg_advisory_unlock(hashtextextended(?, 0))");
			return false;
		}
		catch (SQLException e) {
			throw new IllegalStateException("KEK re-wrap lock: database error (" + e.getSQLState() + ")");
		}
	}

	private static boolean call(Connection connection, String sql) throws SQLException {
		try (PreparedStatement statement = connection.prepareStatement(sql)) {
			statement.setString(1, LOCK_NAME);
			try (ResultSet rs = statement.executeQuery()) {
				return rs.next() && rs.getBoolean(1);
			}
		}
	}
}
