package su.nightexpress.excellenteconomy.resetmoney;

import java.sql.*;import java.nio.file.*;import java.util.*;
import org.sqlite.SQLiteConnection;import org.sqlite.SQLiteConfig;
import su.nightexpress.excellenteconomy.resetmoney.ResetMoneyService.*;

/** Bound provider connector only. Balance save and receipt share one SQLite transaction. */
public final class ResetMoneyRepository {
 @FunctionalInterface public interface Connections {Connection open()throws SQLException;}
 private final WalletCancellationLedger recoveryWallet=new WalletCancellationLedger();
 private final Connections connections;private final String table,providerSha;private String canonicalStore;private final Set<String> restoredRegistries=new HashSet<>();
 public ResetMoneyRepository(Connections connections,String table,String providerSha){this.connections=connections;this.table=identifier(table);this.providerSha=providerSha;}
 static String identifier(String value){if(value==null||!value.matches("[A-Za-z_][A-Za-z0-9_]*"))throw new IllegalArgumentException("Unsupported SQL identifier");return value;}
 private String q(String value){return '"'+identifier(value)+'"';}
 public String authoritySha(UUID server){return MoneySnapshot.sha(("EE-local-authority/1\n"+server+"\n"+canonicalStore+"\n"+table+"\n"+providerSha+"\n"+ResetMoneyService.NIGHTCORE_SHA).getBytes(java.nio.charset.StandardCharsets.UTF_8));}
 private Connection open(boolean writer)throws SQLException {
  Connection c=connections.open();boolean ok=false;
  try{
   if(!"SQLite".equalsIgnoreCase(c.getMetaData().getDatabaseProductName())||!c.getAutoCommit())throw new SQLException("Strict SQLite connection required");
   String current=null;try(Statement s=c.createStatement();ResultSet r=s.executeQuery("PRAGMA database_list")){while(r.next())if("main".equals(r.getString(2)))current=r.getString(3);}
   if(current==null||current.isBlank())throw new SQLException("File-backed primary SQLite required");
   try{current=Path.of(current).toRealPath().toString();}catch(Exception ex){throw new SQLException("Canonical provider store unavailable");}
   synchronized(this){if(canonicalStore==null)canonicalStore=current;else if(!canonicalStore.equals(current))throw new SQLException("Provider store identity changed");}
   String journal=pragmaText(c,"journal_mode");if(!Set.of("delete","truncate","persist","wal").contains(journal.toLowerCase(Locale.ROOT)))throw new SQLException("Unsupported SQLite journal mode");
   if(writer){try(Statement s=c.createStatement()){s.execute("PRAGMA synchronous=FULL");s.execute("PRAGMA busy_timeout=3000");}int sync=pragmaInt(c,"synchronous");if(sync<2||sync>3)throw new SQLException("SQLite durability unavailable");
    c.unwrap(SQLiteConnection.class).getConnectionConfig().setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE);
   }
   ok=true;return c;
  }finally{if(!ok)close(c,true);}
 }
 static String pragmaText(Connection c,String key)throws SQLException{try(Statement s=c.createStatement();ResultSet r=s.executeQuery("PRAGMA "+key)){if(!r.next())throw new SQLException("Missing SQLite pragma");return r.getString(1);}}
 static int pragmaInt(Connection c,String key)throws SQLException{return Integer.parseInt(pragmaText(c,key));}
 private void close(Connection c,boolean poison){if(c==null)return;if(poison)try{c.unwrap(SQLiteConnection.class).close();}catch(Exception ignored){}try{c.close();}catch(Exception ignored){/* observed commit must remain confirmed */}}
 private static String normalizedDdl(String ddl){return ddl.toLowerCase(Locale.ROOT).replaceAll("\\s+","").replace("ifnotexists","");}
 private void validateOwnedSchema(Connection c,String tableName,String expected)throws SQLException{
  try(PreparedStatement q=c.prepareStatement("SELECT sql FROM sqlite_master WHERE type='table' AND name=?")){q.setString(1,tableName);try(ResultSet r=q.executeQuery()){if(!r.next()||r.getString(1)==null||!normalizedDdl(expected).equals(normalizedDdl(r.getString(1))))throw new SQLException("Unknown owned money table layout");}}
  try(PreparedStatement q=c.prepareStatement("SELECT 1 FROM sqlite_master WHERE type='trigger' AND tbl_name=? LIMIT 1")){q.setString(1,tableName);try(ResultSet r=q.executeQuery()){if(r.next())throw new SQLException("Unknown owned money trigger");}}
 }
 public void initialize()throws SQLException {
  try(Connection c=open(true);Statement s=c.createStatement()){
   recoveryWallet.initialize(c);
   s.execute("CREATE TABLE IF NOT EXISTS ee_reset_money_fence (uuid TEXT PRIMARY KEY,tx TEXT NOT NULL,run TEXT NOT NULL,server TEXT NOT NULL,epoch TEXT NOT NULL,role TEXT NOT NULL,phase TEXT NOT NULL,registry_sha TEXT NOT NULL,schema_version INTEGER NOT NULL DEFAULT 1)");validateOwnedSchema(c,"ee_reset_money_fence","CREATE TABLE IF NOT EXISTS ee_reset_money_fence (uuid TEXT PRIMARY KEY,tx TEXT NOT NULL,run TEXT NOT NULL,server TEXT NOT NULL,epoch TEXT NOT NULL,role TEXT NOT NULL,phase TEXT NOT NULL,registry_sha TEXT NOT NULL,schema_version INTEGER NOT NULL DEFAULT 1)");
   s.execute("CREATE TABLE IF NOT EXISTS ee_reset_money_receipt (tx TEXT PRIMARY KEY,uuid TEXT NOT NULL,run TEXT NOT NULL,server TEXT NOT NULL,epoch TEXT NOT NULL,role TEXT NOT NULL,provider_sha TEXT NOT NULL,registry_sha TEXT NOT NULL,authority_sha TEXT NOT NULL,frame BLOB NOT NULL,semantic_sha TEXT NOT NULL,commit_sha TEXT NOT NULL,journal TEXT NOT NULL,synchronous INTEGER NOT NULL,phase TEXT NOT NULL,schema_version INTEGER NOT NULL DEFAULT 1,UNIQUE(uuid,run,server))");validateOwnedSchema(c,"ee_reset_money_receipt","CREATE TABLE IF NOT EXISTS ee_reset_money_receipt (tx TEXT PRIMARY KEY,uuid TEXT NOT NULL,run TEXT NOT NULL,server TEXT NOT NULL,epoch TEXT NOT NULL,role TEXT NOT NULL,provider_sha TEXT NOT NULL,registry_sha TEXT NOT NULL,authority_sha TEXT NOT NULL,frame BLOB NOT NULL,semantic_sha TEXT NOT NULL,commit_sha TEXT NOT NULL,journal TEXT NOT NULL,synchronous INTEGER NOT NULL,phase TEXT NOT NULL,schema_version INTEGER NOT NULL DEFAULT 1,UNIQUE(uuid,run,server))");
   s.execute("CREATE TABLE IF NOT EXISTS ee_wallet_receipt (tx TEXT PRIMARY KEY,uuid TEXT NOT NULL,caller TEXT NOT NULL,amount TEXT NOT NULL,currency TEXT NOT NULL,server TEXT NOT NULL,epoch TEXT NOT NULL,direction TEXT NOT NULL,request_sha TEXT NOT NULL,provider_sha TEXT NOT NULL,authority_sha TEXT NOT NULL,registry_sha TEXT NOT NULL,before_balance TEXT NOT NULL,after_balance TEXT NOT NULL,frame BLOB NOT NULL,commit_sha TEXT NOT NULL,status TEXT NOT NULL,journal TEXT NOT NULL,synchronous INTEGER NOT NULL,fence_epoch TEXT NOT NULL,schema_version INTEGER NOT NULL DEFAULT 1)");validateOwnedSchema(c,"ee_wallet_receipt","CREATE TABLE IF NOT EXISTS ee_wallet_receipt (tx TEXT PRIMARY KEY,uuid TEXT NOT NULL,caller TEXT NOT NULL,amount TEXT NOT NULL,currency TEXT NOT NULL,server TEXT NOT NULL,epoch TEXT NOT NULL,direction TEXT NOT NULL,request_sha TEXT NOT NULL,provider_sha TEXT NOT NULL,authority_sha TEXT NOT NULL,registry_sha TEXT NOT NULL,before_balance TEXT NOT NULL,after_balance TEXT NOT NULL,frame BLOB NOT NULL,commit_sha TEXT NOT NULL,status TEXT NOT NULL,journal TEXT NOT NULL,synchronous INTEGER NOT NULL,fence_epoch TEXT NOT NULL,schema_version INTEGER NOT NULL DEFAULT 1)");
   try(ResultSet r=s.executeQuery("SELECT schema_version FROM ee_wallet_receipt WHERE schema_version<>1 LIMIT 1")){if(r.next())throw new SQLException("Future wallet receipt schema");}
   try(ResultSet r=s.executeQuery("SELECT uuid,tx,run,epoch,schema_version,registry_sha FROM ee_reset_money_fence")){while(r.next()){if(r.getInt(5)!=1||!r.getString(6).matches("[0-9a-f]{64}"))throw new SQLException("Future money fence schema");restoredRegistries.add(r.getString(6));ResetMoneyFence.GLOBAL.restore(UUID.fromString(r.getString(1)),r.getString(2),r.getString(3),UUID.fromString(r.getString(4)));}}
   try(ResultSet r=s.executeQuery("SELECT schema_version FROM ee_reset_money_receipt WHERE schema_version<>1 LIMIT 1")){if(r.next())throw new SQLException("Future money receipt schema");}
  }
 }
 public void requireBootstrapCurrency(String id,String column)throws SQLException{if(restoredRegistries.isEmpty()||id==null||!id.matches("[A-Za-z0-9_-]{1,64}")||!columnExists(column))throw new SQLException("Only persisted native currency columns may be restored");}
 public void validateRestoredRegistry(String current)throws SQLException{if(!restoredRegistries.isEmpty()&&(restoredRegistries.size()!=1||!restoredRegistries.contains(current)))throw new SQLException("Persisted currency registry differs; hold pending accounts");}
 public boolean columnExists(String column)throws SQLException{try(Connection c=open(false);Statement s=c.createStatement();ResultSet r=s.executeQuery("PRAGMA table_info("+q(table)+")")){while(r.next())if(column.equals(r.getString("name")))return true;return false;}}
 MoneyResult prepare(MoneyLease lease){return transaction(c->{
  try(PreparedStatement s=c.prepareStatement("SELECT tx,run,server,epoch,role,schema_version,registry_sha FROM ee_reset_money_fence WHERE uuid=?")){s.setString(1,lease.player().toString());try(ResultSet r=s.executeQuery()){if(r.next()){if(!r.getString(1).equals(lease.tx().toString())||!r.getString(2).equals(lease.run())||!r.getString(3).equals(lease.server().toString())||!r.getString(4).equals(lease.epoch().toString())||!r.getString(5).equals(lease.role())||r.getInt(6)!=1||!lease.registrySha().equals(r.getString(7)))throw new SQLException("Active money identity mismatch");return new MoneyResult(Status.READY,lease,null,"ALREADY_PREPARED");}}}
  try(PreparedStatement s=c.prepareStatement("INSERT INTO ee_reset_money_fence(uuid,tx,run,server,epoch,role,registry_sha,phase) VALUES(?,?,?,?,?,?,?,'READY')")){int i=1;for(String v:List.of(lease.player().toString(),lease.tx().toString(),lease.run(),lease.server().toString(),lease.epoch().toString(),lease.role(),lease.registrySha()))s.setString(i++,v);if(s.executeUpdate()!=1)throw new SQLException("Fence insert rejected");}
  return new MoneyResult(Status.READY,lease,null,"PREPARED");
 });}
 MoneyResult persist(MoneyLease lease,MoneySnapshot snapshot){return transaction(c->{
  requireFence(c,lease);if(!snapshot.player().equals(lease.player())||!snapshot.registrySha().equals(lease.registrySha())||!snapshot.authoritySha().equals(authoritySha(lease.server())))throw new SQLException("Native frame mismatch");
  // Existing receipt is never rewritten and the operation is never automatically replayed.
  try(PreparedStatement s=c.prepareStatement("SELECT tx FROM ee_reset_money_receipt WHERE tx=?")){s.setString(1,lease.tx().toString());try(ResultSet r=s.executeQuery()){if(r.next())throw new SQLException("Receipt already exists; query only");}}
  updateBalances(c,snapshot);
  verifyBalances(c,snapshot);
  String journal=pragmaText(c,"journal_mode");int sync=pragmaInt(c,"synchronous");
  String commit=MoneySnapshot.sha((lease.player()+"\n"+lease.tx()+"\n"+lease.run()+"\n"+lease.server()+"\n"+lease.epoch()+"\n"+lease.role()+"\n"+providerSha+"\n"+snapshot.registrySha()+"\n"+snapshot.authoritySha()+"\n"+snapshot.semanticSha()+"\n"+journal+"\n"+sync).getBytes(java.nio.charset.StandardCharsets.UTF_8));
  try(PreparedStatement s=c.prepareStatement("INSERT INTO ee_reset_money_receipt(tx,uuid,run,server,epoch,role,provider_sha,registry_sha,authority_sha,frame,semantic_sha,commit_sha,journal,synchronous,phase) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,'COMMITTED')")){
   int i=1;for(String v:List.of(lease.tx().toString(),lease.player().toString(),lease.run(),lease.server().toString(),lease.epoch().toString(),lease.role(),providerSha,snapshot.registrySha(),snapshot.authoritySha()))s.setString(i++,v);s.setBytes(i++,snapshot.frameBytes());s.setString(i++,snapshot.semanticSha());s.setString(i++,commit);s.setString(i++,journal);s.setInt(i,sync);if(s.executeUpdate()!=1)throw new SQLException("Receipt insert rejected");
  }
  try(PreparedStatement s=c.prepareStatement("UPDATE ee_reset_money_fence SET phase='COMMITTED' WHERE uuid=? AND tx=? AND epoch=?")){s.setString(1,lease.player().toString());s.setString(2,lease.tx().toString());s.setString(3,lease.epoch().toString());if(s.executeUpdate()!=1)throw new SQLException("Fence changed");}
  MoneyProof proof=new MoneyProof(lease.player(),lease.tx(),lease.run(),lease.server(),lease.epoch(),lease.role(),providerSha,snapshot.registrySha(),snapshot.authoritySha(),snapshot.semanticSha(),snapshot.frameBytes(),commit,journal,sync,"COMMITTED");
  return new MoneyResult(Status.COMMITTED,lease,proof,"COMMITTED");
 });}
 public MoneyResult query(UUID player,UUID tx,String run,UUID server,String expectedRegistry){
  Connection c=null;try{c=open(false);try(PreparedStatement s=c.prepareStatement("SELECT * FROM ee_reset_money_receipt WHERE tx=?")){
   s.setString(1,tx.toString());try(ResultSet r=s.executeQuery()){
    if(!r.next())return new MoneyResult(Status.UNKNOWN,null,null,"NO_COMMITTED_RECEIPT");
    if(r.getInt("schema_version")!=1||!player.toString().equals(r.getString("uuid"))||!run.equals(r.getString("run"))||!server.toString().equals(r.getString("server"))||!providerSha.equals(r.getString("provider_sha"))||!expectedRegistry.equals(r.getString("registry_sha"))||!authoritySha(server).equals(r.getString("authority_sha")))return new MoneyResult(Status.UNKNOWN,null,null,"RECEIPT_IDENTITY_MISMATCH");
    byte[] bytes=r.getBytes("frame");MoneySnapshot snapshot=MoneySnapshot.decode(bytes,authoritySha(server));
    if(!snapshot.player().equals(player)||!snapshot.registrySha().equals(expectedRegistry)||!snapshot.semanticSha().equals(r.getString("semantic_sha")))throw new SQLException("Receipt frame mismatch");
    UUID epoch=UUID.fromString(r.getString("epoch"));String role=r.getString("role"),phase=r.getString("phase"),journal=r.getString("journal");int sync=r.getInt("synchronous");
    if(!Set.of("COMMITTED","FINALIZED").contains(phase)||sync<2||sync>3)throw new SQLException("Receipt proof unsupported");
    MoneyLease lease=new MoneyLease(player,tx,run,server,epoch,role,expectedRegistry);
    String commit=MoneySnapshot.sha((player+"\n"+tx+"\n"+run+"\n"+server+"\n"+epoch+"\n"+role+"\n"+providerSha+"\n"+snapshot.registrySha()+"\n"+snapshot.authoritySha()+"\n"+snapshot.semanticSha()+"\n"+journal+"\n"+sync).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    if(!commit.equals(r.getString("commit_sha")))throw new SQLException("Receipt commit hash mismatch");
    if(phase.equals("COMMITTED")){requireFence(c,lease);verifyBalances(c,snapshot);}
    MoneyProof proof=new MoneyProof(player,tx,run,server,epoch,role,providerSha,expectedRegistry,authoritySha(server),snapshot.semanticSha(),bytes,commit,journal,sync,phase);
    return new MoneyResult(phase.equals("COMMITTED")?Status.COMMITTED:Status.FINALIZED,lease,proof,"FRESH_PRIMARY_RECEIPT");
   }
  }}catch(Exception ex){return new MoneyResult(Status.UNKNOWN,null,null,"FRESH_PRIMARY_QUERY_FAILED");}finally{close(c,false);}
 }
 MoneyResult finalizeLease(MoneyLease lease){return transaction(c->{requireFence(c,lease);try(PreparedStatement s=c.prepareStatement("UPDATE ee_reset_money_receipt SET phase='FINALIZED' WHERE tx=? AND phase='COMMITTED'")){s.setString(1,lease.tx().toString());if(s.executeUpdate()!=1)throw new SQLException("Committed receipt required");}deleteFence(c,lease);return new MoneyResult(Status.FINALIZED,lease,null,"RELEASE_COMMITTED");});}
 MoneyResult abort(MoneyLease lease){return transaction(c->{requireFence(c,lease);try(PreparedStatement s=c.prepareStatement("SELECT tx FROM ee_reset_money_receipt WHERE tx=?")){s.setString(1,lease.tx().toString());try(ResultSet r=s.executeQuery()){if(r.next())throw new SQLException("Saved frame cannot be aborted");}}deleteFence(c,lease);return new MoneyResult(Status.REJECTED,lease,null,"UNWRITTEN_ABORTED");});}
 private void deleteFence(Connection c,MoneyLease lease)throws SQLException{try(PreparedStatement s=c.prepareStatement("DELETE FROM ee_reset_money_fence WHERE uuid=? AND tx=? AND run=? AND server=? AND epoch=?")){s.setString(1,lease.player().toString());s.setString(2,lease.tx().toString());s.setString(3,lease.run());s.setString(4,lease.server().toString());s.setString(5,lease.epoch().toString());if(s.executeUpdate()!=1)throw new SQLException("Fence delete rejected");}}
 private void requireFence(Connection c,MoneyLease lease)throws SQLException{try(PreparedStatement s=c.prepareStatement("SELECT tx,run,server,epoch,role,schema_version,registry_sha FROM ee_reset_money_fence WHERE uuid=?")){s.setString(1,lease.player().toString());try(ResultSet r=s.executeQuery()){if(!r.next()||!lease.tx().toString().equals(r.getString(1))||!lease.run().equals(r.getString(2))||!lease.server().toString().equals(r.getString(3))||!lease.epoch().toString().equals(r.getString(4))||!lease.role().equals(r.getString(5))||r.getInt(6)!=1||!lease.registrySha().equals(r.getString(7)))throw new SQLException("Matching durable fence required");}}}
 private void updateBalances(Connection c,MoneySnapshot snapshot)throws SQLException{String setters=String.join(",",snapshot.columns().values().stream().map(col->q(col)+"=?").toList());try(PreparedStatement s=c.prepareStatement("UPDATE "+q(table)+" SET "+setters+" WHERE uuid=?")){int i=1;for(String id:snapshot.columns().keySet())s.setDouble(i++,snapshot.balances().get(id));s.setString(i,snapshot.player().toString());if(s.executeUpdate()!=1)throw new SQLException("Exactly one existing native account required");}}
 private void verifyBalances(Connection c,MoneySnapshot snapshot)throws SQLException{String columns=String.join(",",snapshot.columns().values().stream().map(this::q).toList());try(PreparedStatement s=c.prepareStatement("SELECT "+columns+" FROM "+q(table)+" WHERE uuid=?")){s.setString(1,snapshot.player().toString());try(ResultSet r=s.executeQuery()){if(!r.next())throw new SQLException("Native account missing");int i=1;for(String id:snapshot.columns().keySet()){double value=r.getDouble(i++);if(r.wasNull()||!Double.isFinite(value)||Double.doubleToLongBits(value)!=Double.doubleToLongBits(snapshot.balances().get(id)))throw new SQLException("Native balance projection mismatch");}if(r.next())throw new SQLException("Duplicate native UUID");}}}
 /** Ordinary provider save keeps dirty until this checked commit; not a reset proof. */
 public void nativeSave(MoneySnapshot snapshot,String name,String settings,long lastSeen,boolean hidden,boolean insert)throws SQLException{
  MoneyResult result=transaction(c->{
   if(insert){List<String> cols=new ArrayList<>(List.of("uuid","name","settings","last_seen","hiddenFromTops"));cols.addAll(snapshot.columns().values());String names=String.join(",",cols.stream().map(this::q).toList());try(PreparedStatement s=c.prepareStatement("INSERT INTO "+q(table)+"("+names+") VALUES("+String.join(",",Collections.nCopies(cols.size(),"?"))+")")){int i=1;s.setString(i++,snapshot.player().toString());s.setString(i++,name);s.setString(i++,settings);s.setLong(i++,lastSeen);s.setBoolean(i++,hidden);for(String id:snapshot.columns().keySet())s.setDouble(i++,snapshot.balances().get(id));if(s.executeUpdate()!=1)throw new SQLException("Native insert rejected");}}
   else {updateBalances(c,snapshot);try(PreparedStatement s=c.prepareStatement("UPDATE "+q(table)+" SET name=?,settings=?,last_seen=?,hiddenFromTops=? WHERE uuid=?")){s.setString(1,name);s.setString(2,settings);s.setLong(3,lastSeen);s.setBoolean(4,hidden);s.setString(5,snapshot.player().toString());if(s.executeUpdate()!=1)throw new SQLException("Native account metadata rejected");}}
   verifyBalances(c,snapshot);return new MoneyResult(Status.COMMITTED,null,null,"NATIVE_SAVED");
  });
  if(result.status()!=Status.COMMITTED)throw new SQLException("Native save outcome: "+result.status());
 }

 private static String decimal(double value){return java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();}
 private String walletCommit(WalletRequest r,String registry,String before,String after,byte[] frame,String status,String journal,int synchronous){return MoneySnapshot.sha(("EE-wallet-commit/1\n"+r.requestSha()+"\n"+providerSha+"\n"+authoritySha(r.server())+"\n"+registry+"\n"+before+"\n"+after+"\n"+MoneySnapshot.sha(frame)+"\n"+status+"\n"+journal+"\n"+synchronous).getBytes(java.nio.charset.StandardCharsets.UTF_8));}
 WalletResult persistWallet(WalletRequest request,MoneyLease lease,MoneySnapshot before,java.util.function.DoubleUnaryOperator limit){
  final WalletResult[] candidate=new WalletResult[1];
  MoneyResult outcome=transaction(c->{
   requireFence(c,lease);if(!lease.role().equals("WALLET")||!lease.run().equals(request.run())||!before.player().equals(request.player())||!before.authoritySha().equals(authoritySha(request.server()))||!before.registrySha().equals(lease.registrySha()))throw new SQLException("Wallet fence identity mismatch");
   try(PreparedStatement q=c.prepareStatement("SELECT tx FROM ee_wallet_receipt WHERE tx=?")){q.setString(1,request.tx().toString());try(ResultSet rows=q.executeQuery()){if(rows.next())throw new SQLException("Wallet receipt exists; query only");}}
   Double old=before.balances().get(request.currency());if(old==null)throw new SQLException("Wallet currency missing");
   if(request.direction().equals("DEBIT")){Map<String,String> previous=recoveryWallet.status(c,request);if(previous.get("status").equals("PAID"))throw new SQLException("Paid native wallet receipt missing; query only");if(previous.get("status").equals("CANCELLED")){candidate[0]=new WalletResult(WalletStatus.REJECTED,null,"WALLET_CANCELLED_DURABLE");return new MoneyResult(Status.COMMITTED,null,null,"CANCELLED");}Map<String,String> durable=recoveryWallet.debit(c,request,table,before.columns().get(request.currency()),old,limit);if(durable.get("status").equals("CANCELLED")&&java.math.BigDecimal.valueOf(old).compareTo(new java.math.BigDecimal(request.amount()))>=0){candidate[0]=new WalletResult(WalletStatus.REJECTED,null,"WALLET_CANCELLED_DURABLE");return new MoneyResult(Status.COMMITTED,null,null,"CANCELLED");}}java.math.BigDecimal previous=java.math.BigDecimal.valueOf(old),amount=new java.math.BigDecimal(request.amount());boolean insufficient=request.direction().equals("DEBIT")&&previous.compareTo(amount)<0;
   java.math.BigDecimal exact=insufficient?previous:request.direction().equals("DEBIT")?previous.subtract(amount):previous.add(amount);double value=exact.doubleValue();if(!Double.isFinite(value)||value<0||java.math.BigDecimal.valueOf(value).compareTo(exact)!=0||limit.applyAsDouble(value)!=value)throw new SQLException("Native exact balance unavailable");
   SortedMap<String,Double> values=new TreeMap<>(before.balances());values.put(request.currency(),value);MoneySnapshot after=new MoneySnapshot(before.player(),before.columns(),values,before.registrySha(),before.authoritySha());updateBalances(c,after);verifyBalances(c,after);
   String status=insufficient?"REJECTED":"CONFIRMED",journal=pragmaText(c,"journal_mode");int sync=pragmaInt(c,"synchronous");String oldDecimal=decimal(old),newDecimal=decimal(value);byte[] frame=after.frameBytes();String commit=walletCommit(request,after.registrySha(),oldDecimal,newDecimal,frame,status,journal,sync);
   try(PreparedStatement q=c.prepareStatement("INSERT INTO ee_wallet_receipt(tx,uuid,caller,amount,currency,server,epoch,direction,request_sha,provider_sha,authority_sha,registry_sha,before_balance,after_balance,frame,commit_sha,status,journal,synchronous,fence_epoch) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")){
    int i=1;for(String text:List.of(request.tx().toString(),request.player().toString(),request.caller(),request.amount(),request.currency(),request.server().toString(),request.epoch().toString(),request.direction(),request.requestSha(),providerSha,authoritySha(request.server()),after.registrySha(),oldDecimal,newDecimal))q.setString(i++,text);q.setBytes(i++,frame);q.setString(i++,commit);q.setString(i++,status);q.setString(i++,journal);q.setInt(i++,sync);q.setString(i,lease.epoch().toString());if(q.executeUpdate()!=1)throw new SQLException("Wallet receipt rejected");
   }
   deleteFence(c,lease);
   WalletProof proof=new WalletProof(request.tx(),request.player(),request.caller(),request.amount(),request.currency(),request.server(),request.epoch(),request.direction(),providerSha,after.authoritySha(),after.registrySha(),oldDecimal,newDecimal,commit,frame,status,journal,sync);
   candidate[0]=new WalletResult(WalletStatus.valueOf(status),proof,insufficient?"INSUFFICIENT_DURABLE":"WALLET_COMMITTED");return new MoneyResult(Status.COMMITTED,null,null,"WALLET_SAVED");
  });
  return outcome.status()==Status.COMMITTED?candidate[0]:new WalletResult(outcome.status()==Status.REJECTED?WalletStatus.REJECTED:WalletStatus.UNKNOWN,null,outcome.reason());
 }
 WalletResult queryWallet(WalletRequest request,String registry){Connection c=null;try{c=open(false);try(PreparedStatement q=c.prepareStatement("SELECT * FROM ee_wallet_receipt WHERE tx=?")){q.setString(1,request.tx().toString());try(ResultSet r=q.executeQuery()){
  if(!r.next())return new WalletResult(WalletStatus.UNKNOWN,null,"NO_WALLET_RECEIPT");
  if(!request.requestSha().equals(r.getString("request_sha")))return new WalletResult(WalletStatus.REJECTED,null,"WALLET_REQUEST_MISMATCH");
  if(r.getInt("schema_version")!=1||!request.player().toString().equals(r.getString("uuid"))||!request.caller().equals(r.getString("caller"))||!request.amount().equals(r.getString("amount"))||!request.currency().equals(r.getString("currency"))||!request.server().toString().equals(r.getString("server"))||!request.epoch().toString().equals(r.getString("epoch"))||!request.direction().equals(r.getString("direction"))||!providerSha.equals(r.getString("provider_sha"))||!authoritySha(request.server()).equals(r.getString("authority_sha"))||!registry.equals(r.getString("registry_sha")))throw new SQLException("Wallet receipt identity mismatch");
  byte[] frame=r.getBytes("frame");MoneySnapshot nativeFrame=MoneySnapshot.decode(frame,authoritySha(request.server()));String before=r.getString("before_balance"),after=r.getString("after_balance"),status=r.getString("status"),journal=r.getString("journal");int sync=r.getInt("synchronous");if(!nativeFrame.player().equals(request.player())||!nativeFrame.registrySha().equals(registry)||!decimal(nativeFrame.balances().get(request.currency())).equals(after)||!Set.of("CONFIRMED","REJECTED").contains(status)||!Set.of("delete","truncate","persist","wal").contains(journal.toLowerCase(Locale.ROOT))||sync<2||sync>3)throw new SQLException("Wallet native proof mismatch");
  java.math.BigDecimal b=new java.math.BigDecimal(before),a=new java.math.BigDecimal(after),amount=new java.math.BigDecimal(request.amount());if(status.equals("CONFIRMED")){if((request.direction().equals("DEBIT")?b.subtract(a):a.subtract(b)).compareTo(amount)!=0)throw new SQLException("Wallet amount proof mismatch");}else if(a.compareTo(b)!=0||!request.direction().equals("DEBIT")||b.compareTo(amount)>=0)throw new SQLException("Wallet rejection proof mismatch");
  String commit=walletCommit(request,registry,before,after,frame,status,journal,sync);if(!commit.equals(r.getString("commit_sha")))throw new SQLException("Wallet commit hash mismatch");
  return new WalletResult(WalletStatus.valueOf(status),new WalletProof(request.tx(),request.player(),request.caller(),request.amount(),request.currency(),request.server(),request.epoch(),request.direction(),providerSha,authoritySha(request.server()),registry,before,after,commit,frame,status,journal,sync),"FRESH_PRIMARY_WALLET_RECEIPT");
 }}}catch(Exception ex){return new WalletResult(WalletStatus.UNKNOWN,null,"WALLET_PRIMARY_QUERY_FAILED");}finally{close(c,false);}}
 MoneyLease walletFence(WalletRequest request)throws SQLException{try(Connection c=open(false);PreparedStatement q=c.prepareStatement("SELECT epoch,server,run,role,schema_version,registry_sha FROM ee_reset_money_fence WHERE uuid=? AND tx=?")){q.setString(1,request.player().toString());q.setString(2,request.tx().toString());try(ResultSet r=q.executeQuery()){if(!r.next())return null;if(!request.server().toString().equals(r.getString(2))||!request.run().equals(r.getString(3))||!r.getString(4).equals("WALLET")||r.getInt(5)!=1)throw new SQLException("Wallet fence mismatch");return new MoneyLease(request.player(),request.tx(),request.run(),request.server(),UUID.fromString(r.getString(1)),"WALLET",r.getString(6));}}}
 MoneyLease completedWalletLease(WalletRequest request,WalletProof proof)throws SQLException{try(Connection c=open(false);PreparedStatement q=c.prepareStatement("SELECT fence_epoch,registry_sha FROM ee_wallet_receipt WHERE tx=? AND request_sha=? AND commit_sha=?")){q.setString(1,request.tx().toString());q.setString(2,request.requestSha());q.setString(3,proof.commitSha());try(ResultSet r=q.executeQuery()){return !r.next()?null:new MoneyLease(request.player(),request.tx(),request.run(),request.server(),UUID.fromString(r.getString(1)),"WALLET",r.getString(2));}}}
 void verifyWalletProjection(MoneySnapshot snapshot)throws SQLException{Connection c=null;try{c=open(false);verifyBalances(c,snapshot);}finally{close(c,false);}}
 public Map<String,String> recoveryWalletStatus(WalletRequest request){try(Connection c=open(false)){return recoveryWallet.status(c,request);}catch(Exception ex){return Map.of("status","UNKNOWN","reason","WALLET_PRIMARY_QUERY_FAILED");}}
 public Map<String,String> recoveryWalletCancel(WalletRequest request){
  final Map<String,String>[] result=new Map[]{null};
  MoneyResult outcome=transaction(c->{
   // Old confirmed operations also prohibit cancellation of an already paid debit.
   try(PreparedStatement q=c.prepareStatement("SELECT request_sha,status FROM ee_wallet_receipt WHERE tx=?")){q.setString(1,request.tx().toString());try(ResultSet r=q.executeQuery()){if(r.next()){if(!request.requestSha().equals(r.getString(1)))throw new SQLException("Wallet request mismatch");if(r.getString(2).equals("CONFIRMED")&&recoveryWallet.status(c,request).get("status").equals("NONE"))throw new SQLException("Legacy paid wallet cannot be cancelled");}}}
   result[0]=recoveryWallet.cancel(c,request);return new MoneyResult(Status.COMMITTED,null,null,"CANCEL_CHECKED");
  });
  return outcome.status()==Status.COMMITTED?result[0]:Map.of("status","UNKNOWN","reason",outcome.reason());
 }
 @FunctionalInterface private interface Work {MoneyResult apply(Connection c)throws Exception;}
 private MoneyResult transaction(Work work){Connection c=null;boolean begun=false,commitAttempted=false,committed=false,poison=false;MoneyResult result;
  try{c=open(true);c.setAutoCommit(false);begun=true;result=work.apply(c);commitAttempted=true;c.commit();committed=true;}
  catch(Exception ex){boolean rollbackKnown=false;if(c!=null&&begun)try{c.rollback();rollbackKnown=true;}catch(Exception ignored){poison=true;}result=new MoneyResult(commitAttempted||begun&&!rollbackKnown?Status.UNKNOWN:Status.REJECTED,null,null,commitAttempted?"COMMIT_UNKNOWN":rollbackKnown?"ROLLED_BACK":"PRE_MUTATION_REJECTED");}
  finally{if(c!=null){if(committed)try{c.setAutoCommit(true);}catch(Exception ignored){poison=true;}else if(!poison&&begun)try{c.setAutoCommit(true);}catch(Exception ignored){poison=true;}close(c,poison);}}
  return result;
 }
}
