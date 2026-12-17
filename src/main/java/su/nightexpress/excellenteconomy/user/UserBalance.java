package su.nightexpress.excellenteconomy.user;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.NonNull;

import su.nightexpress.excellenteconomy.api.currency.ExcellentCurrency;

public class UserBalance {

    private final Map<String, Double> balanceMap;
    private volatile CoinsUser resetOwner;
    private volatile boolean resetRetired;
    public void bindResetOwner(CoinsUser user) { this.resetOwner=user; su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.bind(user.getId(),this); }
    public void retireResetAlias(){resetRetired=true;}
    public void reviveResetAlias(){resetRetired=false;}
    public void assertResetAliasCurrent(){if(resetRetired)throw new su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.Fenced();}
    public void installResetCommitted(java.util.UUID tx,String run,java.util.UUID epoch,java.util.Map<String,Double> values){
        CoinsUser owner=resetOwner;if(owner==null)throw new IllegalStateException("Unbound account");
        var gate=su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL;
        gate.requireSelected(owner.getId(),tx.toString(),run,epoch,this);
        var lock=gate.readLock(owner.getId());lock.lock();try{balanceMap.clear();balanceMap.putAll(values);resetRetired=false;owner.markDirty();}finally{lock.unlock();}
    }
    private void mutateReset(Runnable change){
        CoinsUser owner=resetOwner;
        if(owner==null){change.run();return;}
        assertResetAliasCurrent();
        try(var permit=su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.admit(java.util.List.of(owner.getId()),true)){assertResetAliasCurrent();change.run();owner.markDirty();}
    }
    private <T>T readReset(java.util.function.Supplier<T> read){CoinsUser owner=resetOwner;if(owner==null)return read.get();var lock=su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.readLock(owner.getId());lock.lock();try{return read.get();}finally{lock.unlock();}}


    public UserBalance() {
        this(new ConcurrentHashMap<>());
    }

    public UserBalance(@NonNull Map<String, Double> balanceMap) {
        this.balanceMap = new ConcurrentHashMap<>(balanceMap);
    }

    /**
     * Returns a map of all currency balances.
     * 
     * @return An unmodifiable copy of the balance map.
     */
    @NonNull
    public Map<String, Double> getBalanceMap() {
        return this.readReset(() -> {
        return Map.copyOf(this.balanceMap);
            });
    }

    public void clear() {
        this.mutateReset(() -> {
        this.balanceMap.clear();
            });
    }

    public void clear(@NonNull ExcellentCurrency currency) {
        this.clear(currency.getId());
    }

    public void clear(@NonNull String currencyId) {
        this.mutateReset(() -> {
        this.balanceMap.remove(currencyId);
            });
    }

    public boolean has(@NonNull ExcellentCurrency currency, double amount) {
        return this.get(currency) >= amount;
    }

    public double get(@NonNull ExcellentCurrency currency) {
        return this.get(currency.getId());
    }

    public double get(@NonNull String currencyId) {
        return this.readReset(() -> {
        return Math.max(0, this.balanceMap.getOrDefault(currencyId, 0D));
            });
    }

    public void add(@NonNull ExcellentCurrency currency, double amount) {
        this.add(currency.getId(), amount);
    }

    public void add(@NonNull String currencyId, double amount) {
        this.mutateReset(() -> {
        this.balanceMap.compute(currencyId, (k, v) -> Math.max(0, (v == null ? 0D : v) + Math.abs(amount)));
            });
    }

    public void remove(@NonNull ExcellentCurrency currency, double amount) {
        this.remove(currency.getId(), amount);
    }

    public void remove(@NonNull String currencyId, double amount) {
        this.mutateReset(() -> {
        this.balanceMap.compute(currencyId, (k, v) -> Math.max(0, (v == null ? 0D : v) - Math.abs(amount)));
            });
    }

    public void set(@NonNull ExcellentCurrency currency, double amount) {
        this.set(currency.getId(), currency.floorAndLimit(amount));
    }

    public void set(@NonNull String currencyId, double amount) {
        this.mutateReset(() -> {
        this.balanceMap.put(currencyId, Math.max(0, amount));
            });
    }
}
