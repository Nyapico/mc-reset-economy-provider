package su.nightexpress.excellenteconomy.resetmoney;

import su.nightexpress.excellenteconomy.user.UserBalance;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;

/** Provider-local admission gate. Pending freezes reject before mutation; SQL waits hold no balance lock. */
public final class ResetMoneyFence {
 public static final ResetMoneyFence GLOBAL=new ResetMoneyFence();
 public static final class Fenced extends IllegalStateException {public Fenced(){super("Account retained-money fence is active");}}
 private static final class Account {
  final ReentrantLock balanceLock=new ReentrantLock();
  final Set<UserBalance> aliases=Collections.newSetFromMap(new IdentityHashMap<>());
  int active;boolean frozen;String tx;String run;UUID epoch;UserBalance selected;
 }
 private final Map<UUID,Account> accounts=new HashMap<>();
 private final ThreadLocal<Map<UUID,Integer>> nested=ThreadLocal.withInitial(HashMap::new);
 private final ThreadLocal<Integer> globalNested=ThreadLocal.withInitial(()->0);
 private int globalActive;
 private Account state(UUID id){return accounts.computeIfAbsent(id,k->new Account());}
 public synchronized void bind(UUID id,UserBalance balance){Account s=state(id);s.aliases.add(balance);if(s.frozen && balance!=s.selected)balance.retireResetAlias();}
 public synchronized void restore(UUID player,String tx,String run,UUID epoch){Account s=state(player);s.tx=tx;s.run=run;s.epoch=epoch;s.frozen=true;for(UserBalance alias:s.aliases)alias.retireResetAlias();}
 public Permit admit(Collection<UUID> ids,boolean lockBalances){
  List<UUID> ordered=ids.stream().distinct().sorted().toList();List<Account> states=new ArrayList<>();
  synchronized(this){
   for(UUID id:ordered){Account s=state(id);if(s.tx!=null&&nested.get().getOrDefault(id,0)==0&&globalNested.get()==0)throw new Fenced();states.add(s);}
   for(int i=0;i<ordered.size();i++){states.get(i).active++;nested.get().merge(ordered.get(i),1,Integer::sum);}
  }
  if(lockBalances)for(Account s:states)s.balanceLock.lock();
  return new Permit(ordered,states,lockBalances,false);
 }
 /** Does not grant global or account write admission; used only after strict startup column checks. */
 public Permit readonlyRegistryPermit(){return new Permit(List.of(),List.of(),false,false);}
 public Permit globalWrite(){synchronized(this){if(accounts.values().stream().anyMatch(s->s.tx!=null)&&globalNested.get()==0)throw new Fenced();globalActive++;globalNested.set(globalNested.get()+1);}return new Permit(List.of(),List.of(),false,true);}
 public synchronized UUID pending(UUID player,String tx,String run,UserBalance selected){
  Account s=state(player);
  if(s.tx!=null){if(s.tx.equals(tx)&&s.run.equals(run)&&s.selected==selected)return s.epoch;throw new Fenced();}
  s.tx=tx;s.run=run;s.epoch=UUID.randomUUID();s.selected=selected;
  return s.epoch;
 }
 public synchronized void freezeAliases(UUID player,String tx,String run,UUID epoch){Account s=state(player);if(!drained(player,tx,run,epoch))throw new Fenced();s.frozen=true;for(UserBalance alias:s.aliases)if(alias!=s.selected)alias.retireResetAlias();}
 public synchronized boolean drained(UUID id,String tx,String run,UUID epoch){Account s=state(id);return matching(s,tx,run,epoch)&&s.active==0&&globalActive==0;}
 public synchronized void awaitDrained(UUID id,String tx,String run,UUID epoch,long millis)throws InterruptedException{
  long until=System.nanoTime()+millis*1_000_000L;
  while(!drained(id,tx,run,epoch)){long left=until-System.nanoTime();if(left<=0)throw new Fenced();wait(Math.max(1,left/1_000_000));}
 }
 public synchronized void requireSelected(UUID id,String tx,String run,UUID epoch,UserBalance balance){Account s=state(id);if(!matching(s,tx,run,epoch)||s.selected!=balance||balance==null)throw new Fenced();}
 public synchronized void adoptRestoredTarget(UUID id,String tx,String run,UUID epoch,UserBalance balance){Account s=state(id);if(!matching(s,tx,run,epoch))throw new Fenced();s.selected=balance;if(balance!=null)balance.reviveResetAlias();}
 public synchronized boolean matches(UUID id,String tx,String run,UUID epoch){return matching(state(id),tx,run,epoch);}
 private boolean matching(Account s,String tx,String run,UUID epoch){return Objects.equals(s.tx,tx)&&Objects.equals(s.run,run)&&Objects.equals(s.epoch,epoch);}
 public synchronized void release(UUID id,String tx,String run,UUID epoch,boolean retireSource){Account s=state(id);if(!matching(s,tx,run,epoch))throw new Fenced();if(retireSource&&s.selected!=null)s.selected.retireResetAlias();s.tx=null;s.run=null;s.epoch=null;s.selected=null;s.frozen=false;notifyAll();}
 public synchronized UUID walletEpoch(UUID id,String tx,String run){Account s=state(id);return Objects.equals(s.tx,tx)&&Objects.equals(s.run,run)?s.epoch:null;}
 /** A proven terminal wallet may release a disconnected generation only after retiring every old alias. */
 public synchronized void retireWalletAliasesAndRelease(UUID id,String tx,String run,UUID epoch){Account s=state(id);if(!matching(s,tx,run,epoch)||!drained(id,tx,run,epoch))throw new Fenced();for(UserBalance alias:s.aliases)alias.retireResetAlias();release(id,tx,run,epoch,false);}
 public synchronized boolean hasActive(){return accounts.values().stream().anyMatch(s->s.tx!=null);}
 public synchronized boolean active(UUID id){return state(id).tx!=null;}
 public synchronized ReentrantLock readLock(UUID id){return state(id).balanceLock;}
 public final class Permit implements AutoCloseable {
  private final List<UUID> ids;private final List<Account> states;private final boolean locked,global;private boolean closed;
  Permit(List<UUID> ids,List<Account> states,boolean locked,boolean global){this.ids=ids;this.states=states;this.locked=locked;this.global=global;}
  public void close(){if(closed)return;closed=true;if(locked)for(int i=states.size()-1;i>=0;i--)states.get(i).balanceLock.unlock();synchronized(ResetMoneyFence.this){if(global){globalActive--;globalNested.set(globalNested.get()-1);}for(int i=0;i<ids.size();i++){states.get(i).active--;nested.get().compute(ids.get(i),(k,v)->v==1?null:v-1);}ResetMoneyFence.this.notifyAll();}}
 }
}
