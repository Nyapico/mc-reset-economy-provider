package su.nightexpress.excellenteconomy.resetmoney;
import su.nightexpress.excellenteconomy.EconomyPlugin;
import su.nightexpress.excellenteconomy.data.DataHandler;
import su.nightexpress.excellenteconomy.user.CoinsUser;
import java.util.*;import java.util.concurrent.*;import java.util.function.Function;import java.nio.file.*;

/** Provider-native protocol: captures its own current local balances, never accepts source amounts. */
public final class ResetMoneyService {
 public static final String NIGHTCORE_SHA="b08100995c727e18fdce9e726145b444214ca1a76a9b2403935a87b3ba6bc433";
 public enum Status { READY,COMMITTED,FINALIZED,REJECTED,UNSUPPORTED,UNKNOWN }
 public record MoneyLease(UUID player,UUID tx,String run,UUID server,UUID epoch,String role,String registrySha){}
 public record MoneyResult(Status status,MoneyLease lease,MoneyProof proof,String reason){}
 private final EconomyPlugin plugin;private final DataHandler handler;private final ResetMoneyRepository repository;
 private final ExecutorService worker=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"EE-retained-money");t.setDaemon(true);return t;});
 private volatile Function<Map<String,String>,AutoCloseable> walletAuthority;
 private final Map<UUID,AutoCloseable> walletAdmissions=new HashMap<>();
 private volatile UUID localServer;private volatile Function<Map<String,String>,String> authorityVerifier;private volatile boolean initialized;
 private final String providerJarSha;
 private final String nightcoreJarSha;
 public ResetMoneyService(EconomyPlugin plugin,DataHandler handler){this.plugin=plugin;this.handler=handler;this.providerJarSha=artifactSha();this.nightcoreJarSha=nightcoreArtifactSha();this.repository=new ResetMoneyRepository(()->handler.getConnector().getConnection(),handler.getUsersTable().getName(),providerJarSha);}
 private String nightcoreArtifactSha(){try{return MoneySnapshot.sha(Files.readAllBytes(Path.of(su.nightexpress.nightcore.db.connection.AbstractConnector.class.getProtectionDomain().getCodeSource().getLocation().toURI())));}catch(Exception ex){return "UNPACKAGED_NIGHTCORE";}}
 public String nightcoreJarSha(){return nightcoreJarSha;}
 private String artifactSha(){try{return MoneySnapshot.sha(Files.readAllBytes(Path.of(EconomyPlugin.class.getProtectionDomain().getCodeSource().getLocation().toURI())));}catch(Exception ex){return "UNPACKAGED_PROVIDER";}}
 public void initialize(){try{if(handler.getDatabaseType()!=su.nightexpress.nightcore.db.config.DatabaseType.SQLITE)return;repository.initialize();initialized=true;}catch(Exception ex){throw new IllegalStateException("Retained money store initialization failed",ex);}}
 public int resetMoneyProtocolVersion(){return 1;}
 public String providerJarSha(){return providerJarSha;}
 /** Caller must bind an authoritative MPB phase verifier before capability becomes available. */
 public synchronized void configureAuthority(UUID server,Function<Map<String,String>,String> verifier){Objects.requireNonNull(server);Objects.requireNonNull(verifier);if(localServer!=null&&!localServer.equals(server)||authorityVerifier!=null&&authorityVerifier!=verifier)throw new IllegalStateException("Money authority is already bound");localServer=server;authorityVerifier=verifier;}
 private boolean nativeCapable(){return handler.getDatabaseType()==su.nightexpress.nightcore.db.config.DatabaseType.SQLITE&&initialized&&NIGHTCORE_SHA.equals(nightcoreJarSha)&&localServer!=null&&!providerJarSha.equals("UNPACKAGED_PROVIDER");}
 public boolean capable(){return nativeCapable()&&authorityVerifier!=null;}
 public String authoritySha(){if(!nativeCapable())throw new IllegalStateException("Money authority unavailable");return repository.authoritySha(localServer);}
 public String currencyRegistrySha(){return MoneySnapshot.registrySha(currencyColumns());}
 private SortedMap<String,String> currencyColumns(){return currencyColumns(true);}
 private SortedMap<String,String> currencyColumns(boolean localOnly){SortedMap<String,String> map=new TreeMap<>();Set<String> columns=new HashSet<>();for(var currency:plugin.getAPI().getCurrencies()){String col=ResetMoneyRepository.identifier(currency.getColumnName());if(map.put(currency.getId(),col)!=null||!columns.add(col))throw new IllegalStateException("Currency identity mismatch");}if(map.isEmpty())throw new IllegalStateException("Currency registry empty");return map;}
 private CoinsUser cached(UUID player){return plugin.getAPI().getCachedUserData(player).orElseThrow(()->new IllegalStateException("Native account is not loaded"));}
 public MoneySnapshot captureRetainedMoney(UUID player){if(!capable())throw new IllegalStateException("Strict money provider unavailable");return capture(cached(player),authoritySha(),true);}
 public MoneySnapshot captureNative(CoinsUser user){return capture(user,localServer==null?"NATIVE_SAVE":repository.authoritySha(localServer),false);}
 private MoneySnapshot capture(CoinsUser user,String authority,boolean localOnly){SortedMap<String,String> cols=currencyColumns(localOnly);Map<String,Double> raw=user.getBalance().getBalanceMap();SortedMap<String,Double> values=new TreeMap<>();for(String id:cols.keySet()){Double v=raw.get(id);if(v==null)throw new IllegalStateException("Native currency missing");values.put(id,v);}if(!raw.keySet().equals(cols.keySet()))throw new IllegalStateException("Unregistered native currency");return new MoneySnapshot(user.getId(),cols,values,MoneySnapshot.registrySha(cols),authority);}
 public CompletionStage<MoneyResult> prepareRetainedMoney(UUID player,UUID tx,String run,UUID server,String expectedRegistry){return CompletableFuture.supplyAsync(()->{
  if(!capable()||!Objects.equals(localServer,server)||player==null||tx==null||run==null||run.isBlank())return new MoneyResult(Status.UNSUPPORTED,null,null,"AUTHORITY_UNAVAILABLE");
  MoneyLease lease=null;
  try{String registry=currencyRegistrySha();if(!registry.equals(expectedRegistry))return new MoneyResult(Status.UNSUPPORTED,null,null,"CURRENCY_REGISTRY_CHANGED");String role=verify("PREPARE",player,tx,run,"");if(!Set.of("SOURCE","TARGET").contains(role))return new MoneyResult(Status.REJECTED,null,null,"MPB_PREPARE_NOT_AUTHORIZED");CoinsUser user=cached(player);UUID epoch=ResetMoneyFence.GLOBAL.pending(player,tx.toString(),run,user.getBalance());lease=new MoneyLease(player,tx,run,server,epoch,role,registry);ResetMoneyFence.GLOBAL.awaitDrained(player,tx.toString(),run,epoch,10000);ResetMoneyFence.GLOBAL.freezeAliases(player,tx.toString(),run,epoch);MoneyResult result=repository.prepare(lease);
   if(result.status()==Status.REJECTED)ResetMoneyFence.GLOBAL.release(player,tx.toString(),run,epoch,false);return result;
  }catch(Exception ex){return new MoneyResult(lease==null?Status.REJECTED:Status.UNKNOWN,lease,null,"PREPARE_FAILED");}
 },worker);}
 public CompletionStage<MoneyResult> persistAndVerify(MoneyLease lease){return CompletableFuture.supplyAsync(()->{
  if(!valid(lease))return new MoneyResult(Status.REJECTED,null,null,"STALE_LEASE");
  try{if(!ResetMoneyFence.GLOBAL.drained(lease.player(),lease.tx().toString(),lease.run(),lease.epoch()))return new MoneyResult(Status.UNKNOWN,lease,null,"SAVE_QUEUE_NOT_DRAINED");ResetMoneyFence.GLOBAL.requireSelected(lease.player(),lease.tx().toString(),lease.run(),lease.epoch(),cached(lease.player()).getBalance());MoneySnapshot snapshot=captureRetainedMoney(lease.player());MoneyResult result=repository.persist(lease,snapshot);if(result.status()!=Status.COMMITTED)return result;MoneyResult verified=repository.query(lease.player(),lease.tx(),lease.run(),lease.server(),lease.registrySha());return verified.status()==Status.COMMITTED?verified:new MoneyResult(Status.UNKNOWN,lease,null,"FRESH_PRIMARY_UNCONFIRMED");}catch(Exception ex){return new MoneyResult(Status.UNKNOWN,lease,null,"NATIVE_CAPTURE_FAILED");}
 },worker);}
 public CompletionStage<MoneyResult> queryRetainedMoney(UUID player,UUID tx,String run){return CompletableFuture.supplyAsync(()->{if(!capable())return new MoneyResult(Status.UNSUPPORTED,null,null,"AUTHORITY_UNAVAILABLE");return repository.query(player,tx,run,localServer,currencyRegistrySha());},worker);}
 public CompletionStage<MoneyResult> releaseAfterDepartureOrArrival(UUID player,UUID tx,String run,String phaseProofSha){return CompletableFuture.supplyAsync(()->{
  if(!capable()||phaseProofSha==null||!phaseProofSha.matches("[0-9a-f]{64}"))return new MoneyResult(Status.REJECTED,null,null,"AUTHORITATIVE_PHASE_REQUIRED");
  MoneyResult existing=repository.query(player,tx,run,localServer,currencyRegistrySha());if(existing.status()!=Status.COMMITTED&&existing.status()!=Status.FINALIZED)return existing;MoneyLease lease=existing.lease();String phase=verify("RELEASE",player,tx,run,phaseProofSha);
  if(!(lease.role().equals("SOURCE")&&phase.equals("SOURCE_DEPARTED")||lease.role().equals("TARGET")&&phase.equals("ARRIVED_ACK")))return new MoneyResult(Status.REJECTED,lease,null,"AUTHORITATIVE_PHASE_MISMATCH");
  if(existing.status()==Status.FINALIZED){if(ResetMoneyFence.GLOBAL.matches(player,tx.toString(),run,lease.epoch())){if(lease.role().equals("TARGET"))ResetMoneyFence.GLOBAL.adoptRestoredTarget(player,tx.toString(),run,lease.epoch(),plugin.getAPI().getCachedUserData(player).map(CoinsUser::getBalance).orElse(null));ResetMoneyFence.GLOBAL.release(player,tx.toString(),run,lease.epoch(),lease.role().equals("SOURCE"));}else if(ResetMoneyFence.GLOBAL.active(player))return new MoneyResult(Status.UNKNOWN,lease,null,"FINALIZED_OTHER_FENCE_ACTIVE");return existing;}
  if(!valid(lease))return new MoneyResult(Status.UNKNOWN,lease,null,"LEASE_NOT_RESTORED");MoneyResult result=repository.finalizeLease(lease);if(result.status()==Status.FINALIZED){if(lease.role().equals("TARGET"))ResetMoneyFence.GLOBAL.adoptRestoredTarget(player,tx.toString(),run,lease.epoch(),plugin.getAPI().getCachedUserData(player).map(CoinsUser::getBalance).orElse(null));ResetMoneyFence.GLOBAL.release(player,tx.toString(),run,lease.epoch(),lease.role().equals("SOURCE"));return repository.query(player,tx,run,localServer,lease.registrySha());}return result;
 },worker);}
 public CompletionStage<MoneyResult> abortUnwritten(MoneyLease lease){return CompletableFuture.supplyAsync(()->{if(!valid(lease))return new MoneyResult(Status.REJECTED,null,null,"STALE_LEASE");MoneyResult result=repository.abort(lease);if(result.status()==Status.REJECTED&&result.reason().equals("UNWRITTEN_ABORTED"))ResetMoneyFence.GLOBAL.release(lease.player(),lease.tx().toString(),lease.run(),lease.epoch(),false);return result;},worker);}
 private boolean valid(MoneyLease lease){return capable()&&lease!=null&&localServer.equals(lease.server())&&currencyRegistrySha().equals(lease.registrySha())&&ResetMoneyFence.GLOBAL.matches(lease.player(),lease.tx().toString(),lease.run(),lease.epoch());}
 private String verify(String action,UUID player,UUID tx,String run,String proof){try{return authorityVerifier.apply(Map.of("action",action,"player",player.toString(),"tx",tx.toString(),"run",run,"server",localServer.toString(),"phaseProofSha",proof));}catch(Exception ex){return "REJECTED";}}
 public void nativeSave(CoinsUser user,boolean insert){try(var permit=ResetMoneyFence.GLOBAL.admit(List.of(user.getId()),false)){user.getBalance().assertResetAliasCurrent();long revision=user.resetMoneyRevision();MoneySnapshot snapshot=captureNative(user);repository.nativeSave(snapshot,user.getName(),DataHandler.GSON.toJson(user.getSettingsMap()),user.getLastSeen(),user.isHiddenFromTops(),insert);user.confirmResetMoneySaved(revision);}catch(Exception ex){user.markDirty();throw new IllegalStateException("Native balance save not confirmed",ex);}}
 public void requireBootstrapCurrency(String id,String column){try{repository.requireBootstrapCurrency(id,column);}catch(Exception ex){throw new ResetMoneyFence.Fenced();}}
 public void validateRestoredRegistry(){try{repository.validateRestoredRegistry(currencyRegistrySha());}catch(Exception ex){throw new IllegalStateException("Pending currency registry cannot be restored",ex);}}
 public boolean columnExists(String column){try{return repository.columnExists(column);}catch(Exception ex){throw new IllegalStateException("Native schema unavailable",ex);}}

 public enum WalletStatus {CONFIRMED,REJECTED,UNKNOWN}
 public record WalletResult(WalletStatus status,WalletProof proof,String reason){}
 public int walletProtocolVersion(){return 1;}
 public int recoverableWalletProtocolVersion(){return 2;}
 private WalletRequest recoveryRequest(Map<String,String> values){return new WalletRequest(UUID.fromString(values.get("tx")),UUID.fromString(values.get("player")),values.get("caller"),values.get("amount"),values.get("currency"),UUID.fromString(values.get("server")),UUID.fromString(values.get("epoch")),"DEBIT");}
 public CompletionStage<Map<String,String>> recoverableWalletStatus(Map<String,String> values){Map<String,String> request=Map.copyOf(values);return CompletableFuture.supplyAsync(()->{try{WalletRequest r=recoveryRequest(request);if(!walletCapable(r.server()))return Map.of("status","UNKNOWN","reason","WALLET_AUTHORITY_UNAVAILABLE");return recoveryEvidence(r);}catch(Exception ex){return Map.of("status","REJECTED","reason","INVALID_REQUEST");}},worker);}
 public CompletionStage<Map<String,String>> recoverableWalletCancel(Map<String,String> values){Map<String,String> request=Map.copyOf(values);return CompletableFuture.supplyAsync(()->{try{WalletRequest r=recoveryRequest(request);if(!walletCapable(r.server()))return Map.of("status","UNKNOWN","reason","WALLET_AUTHORITY_UNAVAILABLE");Map<String,String> result=repository.recoveryWalletCancel(r);if(result.get("status").equals("CANCELLED")&&!releaseCancelledWallet(r))return Map.of("status","UNKNOWN","reason","WALLET_CANCEL_RELEASE_PENDING");return result.get("status").equals("PAID")?recoveryEvidence(r):result;}catch(Exception ex){return Map.of("status","REJECTED","reason","INVALID_REQUEST");}},worker);}
 public CompletionStage<Map<String,String>> recoverableDebit(Map<String,String> values){
  WalletRequest r;try{r=recoveryRequest(Map.copyOf(values));}catch(Exception ex){return CompletableFuture.completedFuture(Map.of("status","REJECTED","reason","INVALID_REQUEST"));}
  return walletMutation(r.tx(),r.player(),r.caller(),r.amount(),r.currency(),r.server(),r.epoch(),"DEBIT",true).thenApply(result->{Map<String,String> evidence=recoveryEvidence(r);return evidence.get("status").equals("NONE")&&result.status()==WalletStatus.REJECTED?Map.of("status","REJECTED","reason",result.reason()):evidence;});
 }
 private Map<String,String> recoveryEvidence(WalletRequest request){
  Map<String,String> evidence=repository.recoveryWalletStatus(request);
  if(evidence.get("status").equals("CANCELLED"))return releaseCancelledWallet(request)?evidence:Map.of("status","UNKNOWN","reason","WALLET_CANCEL_RELEASE_PENDING");
  if(!evidence.get("status").equals("PAID"))return evidence;
  WalletResult proof=repository.queryWallet(request,currencyRegistrySha());
  if(proof.status()!=WalletStatus.CONFIRMED||proof.proof()==null)return Map.of("status","UNKNOWN","reason","WALLET_NATIVE_PROOF_PENDING");
  if(!ResetMoneyFence.GLOBAL.active(request.player())){closeWalletAdmission(request.tx());return evidence;}
  try{MoneyLease lease=repository.completedWalletLease(request,proof.proof());if(lease==null||!ResetMoneyFence.GLOBAL.matches(request.player(),request.tx().toString(),request.run(),lease.epoch()))return Map.of("status","UNKNOWN","reason","ACTIVE_IDENTITY_MISMATCH");
   MoneySnapshot committed=MoneySnapshot.decode(proof.proof().frameBytes(),authoritySha());repository.verifyWalletProjection(committed);
   CoinsUser user=plugin.getAPI().getCachedUserData(request.player()).orElse(null);
   if(user==null)ResetMoneyFence.GLOBAL.retireWalletAliasesAndRelease(request.player(),request.tx().toString(),request.run(),lease.epoch());
   else {ResetMoneyFence.GLOBAL.adoptRestoredTarget(request.player(),request.tx().toString(),request.run(),lease.epoch(),user.getBalance());ResetMoneyFence.GLOBAL.freezeAliases(request.player(),request.tx().toString(),request.run(),lease.epoch());user.getBalance().installResetCommitted(request.tx(),request.run(),lease.epoch(),committed.balances());ResetMoneyFence.GLOBAL.release(request.player(),request.tx().toString(),request.run(),lease.epoch(),false);}
   closeWalletAdmission(request.tx());return evidence;
  }catch(Exception ex){return Map.of("status","UNKNOWN","reason","WALLET_CACHE_RECONCILIATION_PENDING");}
 }
 private boolean releaseCancelledWallet(WalletRequest request){try{
  MoneyLease lease=repository.walletFence(request);
  if(lease!=null){MoneyResult aborted=repository.abort(lease);if(!aborted.reason().equals("UNWRITTEN_ABORTED"))return false;}
  UUID epoch=ResetMoneyFence.GLOBAL.walletEpoch(request.player(),request.tx().toString(),request.run());
  if(epoch!=null){CoinsUser cachedUser=plugin.getAPI().getCachedUserData(request.player()).orElse(null);if(cachedUser==null)ResetMoneyFence.GLOBAL.retireWalletAliasesAndRelease(request.player(),request.tx().toString(),request.run(),epoch);else {ResetMoneyFence.GLOBAL.adoptRestoredTarget(request.player(),request.tx().toString(),request.run(),epoch,cachedUser.getBalance());ResetMoneyFence.GLOBAL.freezeAliases(request.player(),request.tx().toString(),request.run(),epoch);ResetMoneyFence.GLOBAL.release(request.player(),request.tx().toString(),request.run(),epoch,false);}}
  closeWalletAdmission(request.tx());return true;
 }catch(Exception ignored){return false;}}

 /** Only trusted MPB startup supplies a fresh-primary, opaque ownership admission. UUID alone cannot enable mutations. */
 public synchronized void configureWalletAuthority(UUID server,Function<Map<String,String>,AutoCloseable> admission){Objects.requireNonNull(server);Objects.requireNonNull(admission);if(localServer!=null&&!localServer.equals(server)||walletAuthority!=null&&walletAuthority!=admission)throw new IllegalStateException("Wallet authority already bound");localServer=server;walletAuthority=admission;}
 public boolean walletCapable(UUID server){return nativeCapable()&&walletAuthority!=null&&Objects.equals(localServer,server);}
 public String walletCurrencyId(){String id=su.nightexpress.excellenteconomy.config.Config.INTEGRATION_VAULT_ECONOMY_CURRENCY.get();var c=plugin.getAPI().getCurrency(id);if(c==null)throw new IllegalStateException("Native Vault currency unregistered");return c.getId();}
 public Map<String,String> walletCapabilityEvidence(){if(!nativeCapable()||walletAuthority==null)throw new IllegalStateException("Wallet unavailable");return Map.of("backend","SQLITE","storage","native-connector-canonical-file","synchronization","pinned-nightcore-skips-sqlite;provider-onSynchronize-sqlite-return","external-writer","none-registered-by-provider","nightcoreSha",nightcoreJarSha,"providerSha",providerJarSha,"authoritySha",authoritySha(),"registrySha",currencyRegistrySha());}
 public CompletionStage<WalletResult> confirmedDebit(UUID tx,UUID player,String caller,String amount,String currency,UUID server,UUID epoch){return walletMutation(tx,player,caller,amount,currency,server,epoch,"DEBIT");}
 public CompletionStage<WalletResult> confirmedCredit(UUID tx,UUID player,String caller,String amount,String currency,UUID server,UUID epoch){return walletMutation(tx,player,caller,amount,currency,server,epoch,"CREDIT");}
 private CompletionStage<WalletResult> walletMutation(UUID tx,UUID player,String caller,String amount,String currency,UUID server,UUID epoch,String direction){return walletMutation(tx,player,caller,amount,currency,server,epoch,direction,false);}
 private CompletionStage<WalletResult> walletMutation(UUID tx,UUID player,String caller,String amount,String currency,UUID server,UUID epoch,String direction,boolean allowZero){return CompletableFuture.supplyAsync(()->{
  WalletRequest request;try{request=new WalletRequest(tx,player,caller,amount,currency,server,epoch,direction);if(!allowZero&&new java.math.BigDecimal(amount).signum()==0)throw new IllegalArgumentException("Positive legacy amount required");}catch(Exception ex){return new WalletResult(WalletStatus.REJECTED,null,"INVALID_REQUEST");}
  if(!walletCapable(server))return new WalletResult(WalletStatus.REJECTED,null,"WALLET_AUTHORITY_UNAVAILABLE");
  WalletResult existing=repository.queryWallet(request,currencyRegistrySha());if(!existing.reason().equals("NO_WALLET_RECEIPT"))return reconcileWallet(request,existing);
  // Active uncertain attempts must only query, never perform another native mutation.
  if(ResetMoneyFence.GLOBAL.active(player))return new WalletResult(WalletStatus.UNKNOWN,null,"ACCOUNT_FENCED_QUERY_ONLY");
  MoneyLease lease=null;
  try{var c=plugin.getAPI().getCurrency(currency);if(c==null||c.floorAndLimit(Double.parseDouble(amount))!=Double.parseDouble(amount))return new WalletResult(WalletStatus.REJECTED,null,"CURRENCY_AMOUNT_UNSUPPORTED");CoinsUser user=cached(player);user.getBalance().assertResetAliasCurrent();UUID fenceEpoch=ResetMoneyFence.GLOBAL.pending(player,tx.toString(),request.run(),user.getBalance());lease=new MoneyLease(player,tx,request.run(),server,fenceEpoch,"WALLET",currencyRegistrySha());ResetMoneyFence.GLOBAL.awaitDrained(player,tx.toString(),request.run(),fenceEpoch,10000);ResetMoneyFence.GLOBAL.freezeAliases(player,tx.toString(),request.run(),fenceEpoch);
   AutoCloseable admission=walletAuthority.apply(Map.of("action","MUTATE","direction",direction,"tx",tx.toString(),"player",player.toString(),"caller",caller,"amount",amount,"currency",currency,"server",server.toString(),"epoch",epoch.toString(),"requestSha",request.requestSha()));if(admission==null){ResetMoneyFence.GLOBAL.release(player,tx.toString(),request.run(),fenceEpoch,false);return new WalletResult(WalletStatus.REJECTED,null,"WALLET_ADMISSION_REJECTED");}walletAdmissions.put(tx,admission);
   MoneyResult prepared=repository.prepare(lease);if(prepared.status()!=Status.READY){if(prepared.status()==Status.REJECTED){ResetMoneyFence.GLOBAL.release(player,tx.toString(),request.run(),fenceEpoch,false);closeWalletAdmission(tx);}return new WalletResult(prepared.status()==Status.REJECTED?WalletStatus.REJECTED:WalletStatus.UNKNOWN,null,"WALLET_PREPARE_"+prepared.status());}
   ResetMoneyFence.GLOBAL.requireSelected(player,tx.toString(),request.run(),fenceEpoch,cached(player).getBalance());MoneySnapshot snapshot=capture(cached(player),authoritySha(),true);
   WalletResult result=repository.persistWallet(request,lease,snapshot,c::floorAndLimit);
   if(result.status()==WalletStatus.UNKNOWN)return result;
   if(result.proof()==null){MoneyResult aborted=repository.abort(lease);if(aborted.status()==Status.REJECTED&&aborted.reason().equals("UNWRITTEN_ABORTED"))ResetMoneyFence.GLOBAL.release(player,tx.toString(),request.run(),fenceEpoch,false);else return new WalletResult(WalletStatus.UNKNOWN,null,"ROLLBACK_RELEASE_UNCONFIRMED");closeWalletAdmission(tx);return result;}
   return reconcileWallet(request,repository.queryWallet(request,currencyRegistrySha()));
  }catch(Exception ex){if(lease!=null&&!walletAdmissions.containsKey(tx)){try{ResetMoneyFence.GLOBAL.release(player,tx.toString(),request.run(),lease.epoch(),false);}catch(Exception ignored){}return new WalletResult(WalletStatus.REJECTED,null,"WALLET_ADMISSION_REJECTED");}return new WalletResult(lease==null?WalletStatus.REJECTED:WalletStatus.UNKNOWN,null,"WALLET_ATTEMPT_FAILED");}
 },worker);}
 public CompletionStage<WalletResult> queryWalletProof(UUID tx,UUID player,String caller,String amount,String currency,UUID server,UUID epoch,String direction){return CompletableFuture.supplyAsync(()->{try{WalletRequest r=new WalletRequest(tx,player,caller,amount,currency,server,epoch,direction);if(new java.math.BigDecimal(amount).signum()==0)return new WalletResult(WalletStatus.REJECTED,null,"INVALID_QUERY");if(!walletCapable(server))return new WalletResult(WalletStatus.UNKNOWN,null,"WALLET_AUTHORITY_UNAVAILABLE");return reconcileWallet(r,repository.queryWallet(r,currencyRegistrySha()));}catch(Exception ex){return new WalletResult(WalletStatus.REJECTED,null,"INVALID_QUERY");}},worker);}
 private WalletResult reconcileWallet(WalletRequest request,WalletResult result){
  if(result.proof()==null)return result;
  if(!ResetMoneyFence.GLOBAL.active(request.player())){closeWalletAdmission(request.tx());return result;}
  if(!walletAdmissions.containsKey(request.tx()))return result; // Restart/query-only never admits a new live generation.
  try{MoneyLease lease=repository.walletFence(request);if(lease==null){lease=repository.completedWalletLease(request,result.proof());}if(lease==null||!ResetMoneyFence.GLOBAL.matches(request.player(),request.tx().toString(),request.run(),lease.epoch()))return new WalletResult(WalletStatus.UNKNOWN,null,"ACTIVE_IDENTITY_MISMATCH");CoinsUser user=cached(request.player());MoneySnapshot committed=MoneySnapshot.decode(result.proof().frameBytes(),authoritySha());repository.verifyWalletProjection(committed);ResetMoneyFence.GLOBAL.adoptRestoredTarget(request.player(),request.tx().toString(),request.run(),lease.epoch(),user.getBalance());ResetMoneyFence.GLOBAL.freezeAliases(request.player(),request.tx().toString(),request.run(),lease.epoch());user.getBalance().installResetCommitted(request.tx(),request.run(),lease.epoch(),committed.balances());ResetMoneyFence.GLOBAL.release(request.player(),request.tx().toString(),request.run(),lease.epoch(),false);closeWalletAdmission(request.tx());return result;}catch(Exception ex){return new WalletResult(WalletStatus.UNKNOWN,null,"WALLET_CACHE_RECONCILIATION_PENDING");}
 }
 private void closeWalletAdmission(UUID tx){AutoCloseable held=walletAdmissions.remove(tx);if(held!=null)try{held.close();}catch(Exception ignored){/* Financial commit classification is preserved; MPB admission remains fail closed. */}}
 public void close(){initialized=false;worker.shutdown();}
}
