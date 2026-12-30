package guru.junaid.directory.proof;

import java.time.Instant;

record RowVersion(String table, String column, long value, Instant updatedAt, boolean isGone) {

    static RowVersion written(String table, String column, long value, Instant updatedAt) {
        return new RowVersion(table, column, value, updatedAt, false);
    }

    static RowVersion deleted(String table, long id) {
        return new RowVersion(table, "id", id, null, true);
    }

    RowVersion gone() {
        return new RowVersion(table, column, value, updatedAt, true);
    }

    boolean isIn(ConnectorLog.Echo echo) {
        if (!table.equals(echo.table())) {
            return false;
        }

        return isGone ? isDeletedBy(echo) : isWrittenBy(echo);
    }

    private boolean isDeletedBy(ConnectorLog.Echo echo) {
        var before = echo.event().path("before");

        return "d".equals(echo.event().path("op").asString("")) && before.path(column).asLong(-1) == value;
    }

    private boolean isWrittenBy(ConnectorLog.Echo echo) {
        var after = echo.event().path("after");

        return after.path(column).asLong(-1) == value
                && updatedAt.equals(Instant.parse(after.path("updated_at").asString("")));
    }
}
