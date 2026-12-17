package su.nightexpress.excellenteconomy.resetmoney;

import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import org.sqlite.SQLiteConfig;

/** Runs the provider's actual balance SQL and cancellation gate on a disposable database. */
public final class WalletCancellationLedgerTest {
    private static String url;
    private static final WalletCancellationLedger ledger=new WalletCancellationLedger();
    private static final String table="ee_f1_balance";
    private static Connection open() throws Exception {
        Connection c;
        if(url.startsWith("jdbc:sqlite:")){
            SQLiteConfig cfg=new SQLiteConfig();cfg.setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE);cfg.setBusyTimeout(10000);
            c=DriverManager.getConnection(url,cfg.toProperties());
        } else c=DriverManager.getConnection(url,"root","");
        return c;
    }
    private static WalletRequest request(UUID player){return new WalletRequest(UUID.randomUUID(),player,"F1_TEST","3000","dom",UUID.randomUUID(),UUID.randomUUID(),"DEBIT");}
    private static double balance(UUID player) throws Exception {try(Connection c=open();PreparedStatement s=c.prepareStatement("SELECT coins FROM "+table+" WHERE uuid=?")){s.setString(1,player.toString());try(ResultSet r=s.executeQuery()){check(r.next(),"balance missing");return r.getDouble(1);}}}
    private static UUID seed() throws Exception {UUID player=UUID.randomUUID();try(Connection c=open();PreparedStatement s=c.prepareStatement("INSERT INTO "+table+"(uuid,coins) VALUES(?,10000)")){s.setString(1,player.toString());s.executeUpdate();}return player;}
    private static Map<String,String> mutate(WalletRequest r,boolean debit) throws Exception {
        try(Connection c=open()){
            c.setAutoCommit(false);
            try{Map<String,String> result=debit?ledger.debit(c,r,table,"coins",10000,x->x):ledger.cancel(c,r);c.commit();return result;}
            catch(Exception ex){c.rollback();throw ex;}
        }
    }
    private static String status(WalletRequest r) throws Exception {try(Connection c=open()){return ledger.status(c,r).get("status");}}
    private static void check(boolean yes,String reason){if(!yes)throw new AssertionError(reason);}
    public static void main(String[] args) throws Exception {
        url=args[0];try(Connection c=open();Statement s=c.createStatement()){ledger.initialize(c);s.execute("CREATE TABLE IF NOT EXISTS "+table+"(uuid VARCHAR(36) PRIMARY KEY,coins DOUBLE NOT NULL)");}
        WalletRequest paid=request(seed());check(mutate(paid,true).get("status").equals("PAID"),"debit");check(mutate(paid,true).get("status").equals("PAID"),"duplicate");check(balance(paid.player())==7000,"double debit");check(mutate(paid,false).get("status").equals("PAID"),"cancel paid");
        WalletRequest cancelled=request(seed());check(status(cancelled).equals("NONE"),"none");check(mutate(cancelled,false).get("status").equals("CANCELLED"),"cancel");check(mutate(cancelled,true).get("status").equals("CANCELLED"),"late debit");check(balance(cancelled.player())==10000,"cancel balance");
        WalletRequest insufficient=new WalletRequest(UUID.randomUUID(),seed(),"F1_TEST","20000","dom",UUID.randomUUID(),UUID.randomUUID(),"DEBIT");check(mutate(insufficient,true).get("status").equals("CANCELLED"),"insufficient not cancelled");check(balance(insufficient.player())==10000,"insufficient balance");
        WalletRequest mismatch=new WalletRequest(paid.tx(),paid.player(),paid.caller(),"4000",paid.currency(),paid.server(),paid.epoch(),"DEBIT");boolean rejected=false;try{mutate(mismatch,true);}catch(SQLException ex){rejected=true;}check(rejected,"mismatched request accepted");check(balance(paid.player())==7000,"mismatch balance");
        ExecutorService workers=Executors.newFixedThreadPool(2);
        try{for(int i=0;i<20;i++){WalletRequest race=request(seed());CountDownLatch begin=new CountDownLatch(1);Future<Map<String,String>> debit=workers.submit(()->{begin.await();return mutate(race,true);});Future<Map<String,String>> cancel=workers.submit(()->{begin.await();return mutate(race,false);});begin.countDown();Map<String,String> d=debit.get(20,TimeUnit.SECONDS),c=cancel.get(20,TimeUnit.SECONDS);String state=status(race);check(Set.of("PAID","CANCELLED").contains(state),"race unresolved");check(d.get("status").equals(state)&&c.get("status").equals(state),"race inconsistent");check(balance(race.player())==(state.equals("PAID")?7000:10000),"race partial update");}}
        finally{workers.shutdownNow();}
        System.out.println("PASS actual EE wallet SQL: duplicate, cancel, late debit, insufficient, payload collision, 20 concurrent debit/cancel; backend="+(url.startsWith("jdbc:sqlite:")?"SQLite":url.contains("18541")?"MySQL 8.4":"MariaDB 11.8"));
    }
}
