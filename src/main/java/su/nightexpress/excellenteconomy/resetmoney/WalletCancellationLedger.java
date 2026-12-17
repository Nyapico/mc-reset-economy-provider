package su.nightexpress.excellenteconomy.resetmoney;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.function.DoubleUnaryOperator;

/** Shared real wallet SQL layer. Every write is called inside the native balance transaction. */
public final class WalletCancellationLedger {
    private static final String TABLE = "ee_wallet_recovery";
    private static String identifier(String s) {
        if (s == null || !s.matches("[A-Za-z_][A-Za-z0-9_]*")) throw new IllegalArgumentException("SQL identifier");
        return "`" + s + "`";
    }
    private static boolean sqlite(Connection c) throws SQLException {
        return c.getMetaData().getDatabaseProductName().equalsIgnoreCase("SQLite");
    }
    public void initialize(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS " + TABLE + " (tx VARCHAR(36) PRIMARY KEY,uuid VARCHAR(36) NOT NULL,caller VARCHAR(128) NOT NULL,amount VARCHAR(80) NOT NULL,currency VARCHAR(64) NOT NULL,server VARCHAR(36) NOT NULL,epoch VARCHAR(36) NOT NULL,request_sha VARCHAR(64) NOT NULL,state VARCHAR(16) NOT NULL,before_balance VARCHAR(80) NOT NULL,after_balance VARCHAR(80) NOT NULL,commit_sha VARCHAR(64) NOT NULL,schema_version INTEGER NOT NULL DEFAULT 1)");
        }
    }
    private static void requireTransaction(Connection c) throws SQLException {
        if (c.getAutoCommit()) throw new SQLException("Wallet balance and ledger require one transaction");
    }
    private void lock(Connection c, WalletRequest r) throws SQLException {
        requireTransaction(c);
        String sql = "INSERT INTO " + TABLE + "(tx,uuid,caller,amount,currency,server,epoch,request_sha,state,before_balance,after_balance,commit_sha) VALUES(?,?,?,?,?,?,?,?,'OPEN','','','')";
        sql += sqlite(c) ? " ON CONFLICT(tx) DO NOTHING" : " ON DUPLICATE KEY UPDATE tx=tx";
        try (PreparedStatement s = c.prepareStatement(sql)) {
            int i=1;
            for (String v : List.of(r.tx().toString(),r.player().toString(),r.caller(),r.amount(),r.currency(),r.server().toString(),r.epoch().toString(),r.requestSha())) s.setString(i++,v);
            s.executeUpdate();
        }
        try (PreparedStatement s = c.prepareStatement("SELECT request_sha FROM " + TABLE + " WHERE tx=?" + (sqlite(c)?"":" FOR UPDATE"))) {
            s.setString(1,r.tx().toString());
            try (ResultSet q = s.executeQuery()) {
                if (!q.next() || !q.getString(1).equals(r.requestSha())) throw new SQLException("Wallet request identity mismatch");
            }
        }
    }
    public Map<String,String> status(Connection c, WalletRequest r) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("SELECT * FROM " + TABLE + " WHERE tx=?")) {
            s.setString(1,r.tx().toString());
            try (ResultSet q = s.executeQuery()) {
                if (!q.next()) return Map.of("status","NONE");
                if (q.getInt("schema_version")!=1 || !q.getString("request_sha").equals(r.requestSha())) throw new SQLException("Wallet request identity mismatch");
                String state=q.getString("state"),before=q.getString("before_balance"),after=q.getString("after_balance"),sha=q.getString("commit_sha");
                if (!Set.of("OPEN","PAID","CANCELLED").contains(state)) throw new SQLException("Wallet state mismatch");
                Map<String,String> m=new TreeMap<>();
                m.put("tx",r.tx().toString());m.put("player",r.player().toString());m.put("caller",r.caller());m.put("amount",r.amount());m.put("currency",r.currency());m.put("server",r.server().toString());m.put("epoch",r.epoch().toString());m.put("requestSha",r.requestSha());m.put("status",state.equals("OPEN")?"NONE":state);m.put("beforeBalance",before);m.put("afterBalance",after);m.put("commitSha",sha);
                for (String key : List.of("uuid","caller","amount","currency","server","epoch")) {
                    String value=key.equals("uuid")?m.get("player"):m.get(key);
                    if (!value.equals(q.getString(key))) throw new SQLException("Wallet ledger evidence mismatch");
                }
                if (!state.equals("OPEN") && !sha.equals(commitSha(r,state,before,after))) throw new SQLException("Wallet evidence hash mismatch");
                if (state.equals("PAID") && new BigDecimal(before).subtract(new BigDecimal(after)).compareTo(new BigDecimal(r.amount()))!=0) throw new SQLException("Wallet debit evidence mismatch");
                return Collections.unmodifiableMap(m);
            }
        }
    }
    private String commitSha(WalletRequest r,String state,String before,String after) {
        return MoneySnapshot.sha(("EE-recoverable-wallet/1\n"+r.requestSha()+"\n"+state+"\n"+before+"\n"+after).getBytes(StandardCharsets.UTF_8));
    }
    private void finish(Connection c, WalletRequest r,String state,String before,String after) throws SQLException {
        try (PreparedStatement s=c.prepareStatement("UPDATE "+TABLE+" SET state=?,before_balance=?,after_balance=?,commit_sha=? WHERE tx=? AND request_sha=? AND state='OPEN'")) {
            s.setString(1,state);s.setString(2,before);s.setString(3,after);s.setString(4,commitSha(r,state,before,after));s.setString(5,r.tx().toString());s.setString(6,r.requestSha());
            if(s.executeUpdate()!=1)throw new SQLException("Wallet terminal transition rejected");
        }
    }
    public Map<String,String> cancel(Connection c,WalletRequest r) throws SQLException {
        lock(c,r);Map<String,String> existing=status(c,r);
        if(existing.get("status").equals("NONE"))finish(c,r,"CANCELLED","","");
        return status(c,r);
    }
    /** Performs the actual provider balance SQL and durable debit atomically; reused by acceptance tests. */
    public Map<String,String> debit(Connection c,WalletRequest r,String balanceTable,String currencyColumn,double before,DoubleUnaryOperator limit) throws SQLException {
        if(!r.direction().equals("DEBIT"))throw new SQLException("Debit required");
        lock(c,r);Map<String,String> existing=status(c,r);
        if(!existing.get("status").equals("NONE"))return existing;
        if(!Double.isFinite(before)||before<0)throw new SQLException("Native balance invalid");
        BigDecimal old=BigDecimal.valueOf(before),amount=new BigDecimal(r.amount());
        if(old.compareTo(amount)<0){finish(c,r,"CANCELLED","","");return status(c,r);}
        BigDecimal exact=old.subtract(amount);double after=exact.doubleValue();
        if(!Double.isFinite(after)||after<0||BigDecimal.valueOf(after).compareTo(exact)!=0||limit.applyAsDouble(after)!=after)throw new SQLException("Native exact balance unavailable");
        try(PreparedStatement s=c.prepareStatement("UPDATE "+identifier(balanceTable)+" SET "+identifier(currencyColumn)+"=? WHERE uuid=?")){
            s.setDouble(1,after);s.setString(2,r.player().toString());if(s.executeUpdate()!=1)throw new SQLException("Existing native balance required");
        }
        try(PreparedStatement s=c.prepareStatement("SELECT "+identifier(currencyColumn)+" FROM "+identifier(balanceTable)+" WHERE uuid=?")){
            s.setString(1,r.player().toString());try(ResultSet q=s.executeQuery()){if(!q.next()||q.getDouble(1)!=after||q.wasNull()||q.next())throw new SQLException("Native balance projection mismatch");}
        }
        finish(c,r,"PAID",old.stripTrailingZeros().toPlainString(),exact.stripTrailingZeros().toPlainString());
        return status(c,r);
    }
}
