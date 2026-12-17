package su.nightexpress.excellenteconomy.resetmoney;
import su.nightexpress.excellenteconomy.*;import su.nightexpress.excellenteconomy.user.*;import su.nightexpress.excellenteconomy.currency.*;import su.nightexpress.excellenteconomy.api.currency.*;import su.nightexpress.excellenteconomy.api.currency.operation.*;import su.nightexpress.excellenteconomy.data.*;import su.nightexpress.nightcore.db.connection.*;import su.nightexpress.nightcore.db.connection.impl.*;import su.nightexpress.nightcore.db.config.*;import su.nightexpress.nightcore.user.cache.*;import su.nightexpress.nightcore.db.table.*;import su.nightexpress.excellenteconomy.resetmoney.ResetMoneyService.*;
import java.util.*;import java.nio.file.*;import java.sql.*;import java.util.concurrent.*;import java.lang.reflect.*;import com.zaxxer.hikari.*;

public class RecoverableWalletServiceTest {
 static int checks;static sun.misc.Unsafe unsafe;static final String TABLE="excellenteconomy_users";
 static void check(boolean b,String s){checks++;if(!b)throw new AssertionError(s);}
 static void denied(Runnable r,String s){boolean b=false;try{r.run();}catch(ResetMoneyFence.Fenced e){b=true;}check(b,s);}
 static void set(Object o,String name,Object value)throws Exception{Class<?> c=o.getClass();while(c!=null){try{Field f=c.getDeclaredField(name);f.setAccessible(true);f.set(o,value);return;}catch(NoSuchFieldException e){c=c.getSuperclass();}}throw new NoSuchFieldException(name);}
 static <T>T allocate(Class<T> c)throws Exception{return c.cast(unsafe.allocateInstance(c));}
 static ExcellentCurrency currency(String id){return (ExcellentCurrency)Proxy.newProxyInstance(RecoverableWalletServiceTest.class.getClassLoader(),new Class[]{ExcellentCurrency.class},(p,m,a)->{return switch(m.getName()){case "getId","getColumnName","getName"->id;case "isSynchronizable"->true;case "isPrimary"->false;case "floorAndLimit","floorIfNeeded"->a[0];case "hashCode"->id.hashCode();case "equals"->p==a[0];case "getStartValue"->0D;case "toString"->id;default->m.getReturnType()==boolean.class?true:m.getReturnType()==double.class?0D:null;};});}
 static class Environment implements AutoCloseable{
  final Path file;final HikariDataSource pool;final SQLiteConnector connector;final DataHandler handler;final EconomyPlugin plugin;final UserManager users;final ResetMoneyService service;final UUID server;final UUID player;final CoinsUser user;final java.util.concurrent.atomic.AtomicInteger walletOpened=new java.util.concurrent.atomic.AtomicInteger(),walletClosed=new java.util.concurrent.atomic.AtomicInteger();
  Environment(Path file,double money,double coins)throws Exception{this(file,money,coins,UUID.randomUUID(),UUID.randomUUID(),false,"SOURCE");}
  Environment(Path file,double money,double coins,UUID player,UUID server,boolean reopen,String role)throws Exception{this(file,money,coins,player,server,reopen,role,false);}
  Environment(Path file,double money,double coins,UUID player,UUID server,boolean reopen,String role,boolean bootstrap)throws Exception{
   this.player=player;this.server=server;this.file=file;HikariConfig cfg=new HikariConfig();cfg.setJdbcUrl("jdbc:sqlite:"+file);cfg.setMaximumPoolSize(1);cfg.setMinimumIdle(0);pool=new HikariDataSource(cfg);
   try(Connection c=pool.getConnection();Statement s=c.createStatement()){s.execute("CREATE TABLE IF NOT EXISTS "+TABLE+" (id INTEGER PRIMARY KEY,uuid TEXT,name TEXT,settings TEXT,last_seen INTEGER,hiddenFromTops INTEGER,money REAL,coins REAL)");if(!reopen)try(PreparedStatement i=c.prepareStatement("INSERT INTO "+TABLE+"(uuid,name,settings,last_seen,hiddenFromTops,money,coins) VALUES(?,'native','{}',1,0,?,?)")){i.setString(1,player.toString());i.setDouble(2,money);i.setDouble(3,coins);i.executeUpdate();}}
   connector=allocate(SQLiteConnector.class);set(connector,"dataSource",pool);set(connector,"type",DatabaseType.SQLITE);
   handler=allocate(DataHandler.class);set(handler,"connector",connector);set(handler,"databaseType",DatabaseType.SQLITE);set(handler,"usersTable",Table.builder(TABLE).build());
   plugin=allocate(EconomyPlugin.class);set(plugin,"dataHandler",handler);set(plugin,"logger",java.util.logging.Logger.getLogger("EE-fixture"));CurrencyRegistry registry=new CurrencyRegistry();if(!bootstrap){registry.add(currency("money"));registry.add(currency("coins"));}set(plugin,"currencyRegistry",registry);
   users=allocate(UserManager.class);UserRepository<CoinsUser> repo=new UserRepository<>();set(users,"repository",repo);set(plugin,"userManager",users);
   ExcellentEconomyProvider api=new ExcellentEconomyProvider(plugin);set(plugin,"api",api);
   service=new ResetMoneyService(plugin,handler);set(handler,"resetMoney",service);try{service.initialize();}catch(Exception ex){pool.close();throw ex;}
   if(bootstrap){DataColumns.clearCache();CurrencyManager manager=allocate(CurrencyManager.class);set(manager,"plugin",plugin);set(manager,"registry",registry);set(manager,"dataHandler",handler);set(manager,"userManager",users);set(manager,"resetRegistryBootstrapThread",Thread.currentThread());check(manager.registerCurrency(currency("money"))&&manager.registerCurrency(currency("coins")),"initialize restores pending before existing currency bootstrap registers");service.validateRestoredRegistry();set(manager,"resetRegistryBootstrapThread",null);check(!manager.registerCurrency(currency("other"))&&!manager.unregisterCurrency("money"),"restored runtime new registry changes rejected");set(plugin,"currencyManager",manager);}
   user=new CoinsUser(player,"native",new UserBalance(Map.of("money",money,"coins",coins)),Map.of(),1,false);repo.addPermanent(user);service.configureAuthority(server, m->m.get("action").equals("PREPARE")?role:m.get("phaseProofSha").equals("a".repeat(64))?(role.equals("SOURCE")?"SOURCE_DEPARTED":"ARRIVED_ACK"):"REJECTED");service.configureWalletAuthority(server,request->{walletOpened.incrementAndGet();return ()->walletClosed.incrementAndGet();});
  }
  MoneyLease lease(String run)throws Exception{MoneyResult r=service.prepareRetainedMoney(player,UUID.randomUUID(),run,server,service.currencyRegistrySha()).toCompletableFuture().get(15,TimeUnit.SECONDS);check(r.status()==Status.READY,"prepare READY "+r);return r.lease();}
  double money()throws Exception{try(Connection c=DriverManager.getConnection("jdbc:sqlite:"+file);PreparedStatement s=c.prepareStatement("SELECT money FROM "+TABLE+" WHERE uuid=?")){s.setString(1,player.toString());try(ResultSet r=s.executeQuery()){r.next();return r.getDouble(1);}}}
  long receipts()throws Exception{try(Connection c=DriverManager.getConnection("jdbc:sqlite:"+file);Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT count(*) FROM ee_reset_money_receipt")){r.next();return r.getLong(1);}}
  public void close(){service.close();pool.close();}
 }
 static class FaultPool extends HikariDataSource{
  HikariDataSource delegate;String mode;boolean wallet;FaultPool(HikariDataSource d,String m){delegate=d;wallet=m.startsWith("WALLET_");mode=wallet?m.substring(7):m;}
  public Connection getConnection()throws SQLException{Connection c=delegate.getConnection();boolean[] armed={false};if(mode.equals("QUERY_ONLY"))try(Statement st=c.createStatement()){st.execute("PRAGMA query_only=ON");}return (Connection)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{Connection.class},(p,m,a)->{try{
   if(m.getName().equals("prepareStatement")&&a[0].toString().startsWith("UPDATE \""+TABLE+"\""))armed[0]=true;
   if(wallet&&!armed[0])return m.invoke(c,a);
   if(m.getName().equals("commit")&&mode.equals("CRASH_BEFORE")){Runtime.getRuntime().halt(25);}
   if(m.getName().equals("commit")&&mode.equals("CRASH_AFTER")){c.commit();Runtime.getRuntime().halt(26);}
   if(m.getName().equals("commit")&&mode.equals("COMMIT_LOST")){c.commit();throw new SQLException("injected commit response loss");}
   if(m.getName().equals("commit")&&mode.equals("COMMIT_BEFORE"))throw new SQLException("injected no commit");
   if(m.getName().equals("close")&&mode.equals("CLOSE_LOST")){c.close();throw new SQLException("injected cleanup response loss");}
   if(m.getName().equals("rollback")&&mode.equals("ROLLBACK_LOST"))throw new SQLException("injected rollback failure");
   Object out=m.invoke(c,a);if(m.getName().equals("prepareStatement")&&a[0].toString().startsWith("UPDATE \""+TABLE+"\"")&&mode.equals("ROLLBACK_LOST")){PreparedStatement st=(PreparedStatement)out;return Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{PreparedStatement.class},(pp,mm,aa)->{try{if(mm.getName().equals("executeUpdate")){st.executeUpdate();throw new SQLException("injected after native update");}return mm.invoke(st,aa);}catch(InvocationTargetException ex){throw ex.getCause();}});}return out;
  }catch(InvocationTargetException ex){throw ex.getCause();}});}
 }
 public static void main(String[]args)throws Exception{
  Field field=sun.misc.Unsafe.class.getDeclaredField("theUnsafe");field.setAccessible(true);unsafe=(sun.misc.Unsafe)field.get(null);Path root=Path.of(args[0]);Files.createDirectories(root);
  for(String mode:List.of("COMMIT_LOST","COMMIT_BEFORE"))try(Environment e=new Environment(root.resolve(mode+".db"),100,3)){
   Map<String,String> req=request(e,"10");set(e.connector,"dataSource",new FaultPool(e.pool,"WALLET_"+mode));
   WalletResult lost=e.service.confirmedDebit(UUID.fromString(req.get("tx")),e.player,req.get("caller"),req.get("amount"),req.get("currency"),e.server,UUID.fromString(req.get("epoch"))).toCompletableFuture().get();
   check(lost.status()==WalletStatus.UNKNOWN,"fault starts unknown");set(e.connector,"dataSource",e.pool);
   Map<String,String> resolved=mode.equals("COMMIT_LOST")?e.service.recoverableWalletStatus(req).toCompletableFuture().get():e.service.recoverableWalletCancel(req).toCompletableFuture().get();
   check(resolved.get("status").equals(mode.equals("COMMIT_LOST")?"PAID":"CANCELLED"),"new API converges");check(!ResetMoneyFence.GLOBAL.active(e.player)&&e.walletClosed.get()==1,"new API clears fence and admission");check(e.money()==(mode.equals("COMMIT_LOST")?90:100)&&e.user.getBalance().get("money")==e.money(),"live DB cache agree");
   e.service.nativeSave(e.user,false);check(e.money()==(mode.equals("COMMIT_LOST")?90:100),"autosave no wallet rollback");
  }
  try(Environment e=new Environment(root.resolve("offline-paid.db"),100,3)){
   Map<String,String> req=request(e,"10");set(e.connector,"dataSource",new FaultPool(e.pool,"WALLET_COMMIT_LOST"));e.service.confirmedDebit(UUID.fromString(req.get("tx")),e.player,req.get("caller"),"10","money",e.server,UUID.fromString(req.get("epoch"))).toCompletableFuture().get();set(e.connector,"dataSource",e.pool);
   Field repository=e.users.getClass().getSuperclass().getDeclaredField("repository");repository.setAccessible(true);((UserRepository<CoinsUser>)repository.get(e.users)).remove(e.player);
   check(e.service.recoverableWalletStatus(req).toCompletableFuture().get().get("status").equals("PAID"),"offline paid proof");check(!ResetMoneyFence.GLOBAL.active(e.player)&&e.walletClosed.get()==1,"offline clears fence admission");denied(()->e.user.getBalance().add("money",1),"offline old alias permanently retired");
   CoinsUser reloaded=new CoinsUser(e.player,"reload",new UserBalance(Map.of("money",e.money(),"coins",3D)),Map.of(),1,false);((UserRepository<CoinsUser>)repository.get(e.users)).addPermanent(reloaded);e.service.nativeSave(reloaded,false);check(e.money()==90,"fresh load preserves paid value");
  }
  try(Environment e=new Environment(root.resolve("cancel-no-db-fence.db"),100,3)){
   Map<String,String> req=request(e,"10");set(e.connector,"dataSource",new FaultPool(e.pool,"COMMIT_BEFORE"));e.service.confirmedDebit(UUID.fromString(req.get("tx")),e.player,req.get("caller"),"10","money",e.server,UUID.fromString(req.get("epoch"))).toCompletableFuture().get();set(e.connector,"dataSource",e.pool);
   check(ResetMoneyFence.GLOBAL.active(e.player),"prepare rollback leaves RAM uncertain fence");check(e.service.recoverableWalletCancel(req).toCompletableFuture().get().get("status").equals("CANCELLED"),"cancel no durable fence");check(!ResetMoneyFence.GLOBAL.active(e.player)&&e.walletClosed.get()==1,"no durable fence still closes admission and RAM");
  }
  try(Environment e=new Environment(root.resolve("free.db"),100,3)){
   Map<String,String> req=request(e,"0");check(e.service.recoverableDebit(req).toCompletableFuture().get().get("status").equals("PAID")&&e.money()==100,"new free operation paid zero delta");check(e.service.recoverableDebit(req).toCompletableFuture().get().get("status").equals("PAID")&&e.money()==100,"free duplicate");check(e.service.confirmedDebit(UUID.randomUUID(),e.player,"legacy.zero","0","money",e.server,UUID.randomUUID()).toCompletableFuture().get().status()==WalletStatus.REJECTED,"old zero behavior preserved");
  }
  try(Environment e=new Environment(root.resolve("new-api-commit-lost.db"),100,3)){
   Map<String,String> req=request(e,"10");set(e.connector,"dataSource",new FaultPool(e.pool,"WALLET_COMMIT_LOST"));Map<String,String> paid=e.service.recoverableDebit(req).toCompletableFuture().get();set(e.connector,"dataSource",e.pool);check(paid.get("status").equals("PAID")&&e.money()==90&&e.user.getBalance().get("money")==90&&!ResetMoneyFence.GLOBAL.active(e.player)&&e.walletClosed.get()==1,"new debit uncertain reply never exposes paid before cache/fence convergence");
  }
  Path restartFile=root.resolve("cancel-restart.db");UUID restartPlayer=UUID.randomUUID(),restartServer=UUID.randomUUID();Map<String,String> restartRequest;
  try(Environment e=new Environment(restartFile,100,3,restartPlayer,restartServer,false,"SOURCE")){
   restartRequest=request(e,"10");set(e.connector,"dataSource",new FaultPool(e.pool,"WALLET_COMMIT_BEFORE"));e.service.confirmedDebit(UUID.fromString(restartRequest.get("tx")),e.player,restartRequest.get("caller"),"10","money",e.server,UUID.fromString(restartRequest.get("epoch"))).toCompletableFuture().get();set(e.connector,"dataSource",e.pool);
  }
  try(Environment e=new Environment(restartFile,100,3,restartPlayer,restartServer,true,"SOURCE")){
   check(ResetMoneyFence.GLOBAL.active(e.player),"restart pending fence restored");check(e.service.recoverableWalletCancel(restartRequest).toCompletableFuture().get().get("status").equals("CANCELLED")&&!ResetMoneyFence.GLOBAL.active(e.player),"restart cancellation clears persisted barrier");e.user.getBalance().add("money",1);e.service.nativeSave(e.user,false);check(e.money()==101,"restart cancellation revives current canonical alias");
  }
  try(Environment e=new Environment(root.resolve("same-player-two-tx.db"),100,3)){
   CompletableFuture<Map<String,String>> a=e.service.recoverableDebit(request(e,"10")).toCompletableFuture(),b=e.service.recoverableDebit(request(e,"10")).toCompletableFuture();check(a.get().get("status").equals("PAID")&&b.get().get("status").equals("PAID")&&e.money()==80&&e.user.getBalance().get("money")==80&&!ResetMoneyFence.GLOBAL.active(e.player),"native service serializes same UUID different tx without lost update");
  }
  System.out.println("PASS recoverable public API real SQLite provider: commit response loss, live cache reconcile, offline alias retirement/reload, cancellation with no durable fence, free debit, legacy zero rejection, restored cancellation alias, new API commit response loss, same UUID two tx; checks="+checks);
 }
 static Map<String,String> request(Environment e,String amount){return Map.of("tx",UUID.randomUUID().toString(),"player",e.player.toString(),"caller","fixture.recovery","amount",amount,"currency","money","server",e.server.toString(),"epoch",UUID.randomUUID().toString());}
}
