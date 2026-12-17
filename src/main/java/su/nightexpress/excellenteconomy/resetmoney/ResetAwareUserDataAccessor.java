package su.nightexpress.excellenteconomy.resetmoney;
import su.nightexpress.excellenteconomy.data.DataHandler;import su.nightexpress.excellenteconomy.user.CoinsUser;import su.nightexpress.nightcore.user.data.DefaultUserDataAccessor;import java.util.*;
/** EE-only checked SQLite persistence. No early mark-clean; failure remains dirty. */
public final class ResetAwareUserDataAccessor extends DefaultUserDataAccessor<CoinsUser>{
 private final DataHandler handler;
 public ResetAwareUserDataAccessor(DataHandler handler){super(handler,handler);this.handler=handler;}
 @Override public void update(CoinsUser user){handler.resetMoneyService().nativeSave(user,false);}
 @Override public void update(Collection<CoinsUser> users){for(CoinsUser user:users)try{update(user);}catch(RuntimeException ex){user.markDirty();}}
 @Override public void tinyUpdate(CoinsUser user){update(user);}
 @Override public void tinyUpdate(Collection<CoinsUser> users){update(users);}
 @Override public void insert(CoinsUser user){handler.resetMoneyService().nativeSave(user,true);}
 @Override public void insert(Collection<CoinsUser> users){for(CoinsUser user:users)insert(user);}
}
