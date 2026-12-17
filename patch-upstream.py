from pathlib import Path
import shutil
root=Path(__file__).resolve().parent
src=root/'src/main/java';up=root/'vendor/src/main/java';base='su/nightexpress/excellenteconomy/'
# All original classes are compiled from official pinned source; explicit overrides are copied once.
for rel in ['user/UserBalance.java','user/CoinsUser.java','user/UserManager.java','data/DataHandler.java','currency/CurrencyManager.java','ExcellentEconomyProvider.java']:
 p=src/(base+rel);p.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(up/(base+rel),p)
def wrap(s,needle,prefix,suffix):
 start=s.index(needle);brace=s.index('{',start);depth=1;end=brace+1
 while depth:
  if s[end]=='{':depth+=1
  if s[end]=='}':depth-=1
  end+=1
 body=s[brace+1:end-1]
 if needle=='public boolean send(':
  prefix=prefix.replace('targetUser.getId()),true)','targetUser.getId()),false)')
  marker='        CoinsUser fromUser = this.userManager.getOrFetch(sender);'
  body=body.replace(marker,marker+'\n        try(var balancePermit=su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.admit(java.util.List.of(sender.getUniqueId(),targetUser.getId()),true)){\n        fromUser.getBalance().assertResetAliasCurrent();targetUser.getBalance().assertResetAliasCurrent();')
  suffix='        }\n'+suffix
 if needle=='public boolean exchange(':
  prefix=prefix.replace('player.getUniqueId()),true)','player.getUniqueId()),false)')
  marker='        CoinsUser user = this.userManager.getOrFetch(player);'
  body=body.replace(marker,marker+'\n        try(var balancePermit=su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.admit(java.util.List.of(player.getUniqueId()),true)){\n        user.getBalance().assertResetAliasCurrent();')
  suffix='        }\n'+suffix
 return s[:brace+1]+'\n'+prefix+body+suffix+s[end-1:]
p=src/(base+'user/UserBalance.java');s=p.read_text().replace('    private final Map<String, Double> balanceMap;', '''    private final Map<String, Double> balanceMap;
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
''')
for needle in ['public void clear()','public void clear(@NonNull String currencyId)','public void add(@NonNull String currencyId, double amount)','public void remove(@NonNull String currencyId, double amount)','public void set(@NonNull String currencyId, double amount)']:
 s=wrap(s,needle,'        this.mutateReset(() -> {','        });\n    ')
s=wrap(s,'public Map<String, Double> getBalanceMap()','        return this.readReset(() -> {','        });\n    ')
s=wrap(s,'public double get(@NonNull String currencyId)','        return this.readReset(() -> {','        });\n    ')
p.write_text(s)
p=src/(base+'user/CoinsUser.java');s=p.read_text().replace('        this.balance = balance;','        this.balance = balance;\n        this.balance.bindResetOwner(this);')
s=s.replace('    private long    lastSeen;', '''    private volatile long resetRevision;
    @Override public synchronized void markDirty(){super.markDirty();resetRevision++;}
    // Stock NightCore marks clean before SQL; only the checked EE accessor may acknowledge saves.
    @Override public void markClean(){}
    public synchronized long resetMoneyRevision(){return resetRevision;}
    public synchronized void confirmResetMoneySaved(long revision){if(resetRevision==revision)super.markClean();}
    private long    lastSeen;''')
for needle in ['public void editBalance(','public void resetBalance(@NonNull Collection<ExcellentCurrency> currencies)']:
 s=wrap(s,needle,'        this.balance.assertResetAliasCurrent();\n        try(var permit=su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.admit(java.util.List.of(getId()),true)){','        }\n    ')
p.write_text(s)
p=src/(base+'user/UserManager.java');s=p.read_text().replace('new DefaultUserDataAccessor<>(dataHandler, dataHandler)','new su.nightexpress.excellenteconomy.resetmoney.ResetAwareUserDataAccessor(dataHandler)')
s=s.replace('    @Override\n    protected void handleJoin', '''    @Override public void saveDirty() {
        var dirty=this.getRepository().getAll().stream().filter(CoinsUser::isDirty).toList();
        if(!dirty.isEmpty())this.getDataAccessor().update(dirty);
    }

    @Override
    protected void handleJoin''')
p.write_text(s)
p=src/(base+'ExcellentEconomyProvider.java');s=p.read_text().replace('    @Override\n    @NonNull\n    public EconomyPlugin plugin()', '''    public su.nightexpress.excellenteconomy.resetmoney.ResetMoneyService resetMoneyService(){return this.dataHandler().resetMoneyService();}

    @Override
    @NonNull
    public EconomyPlugin plugin()''');p.write_text(s)
p=src/(base+'data/DataHandler.java');s=p.read_text().replace('        if (!this.synchronizationActive) return;', '        if (this.getDatabaseType() == su.nightexpress.nightcore.db.config.DatabaseType.SQLITE) return;\n        if (!this.synchronizationActive) return;').replace('    private final Table usersTable;', '''    private final Table usersTable;
    private su.nightexpress.excellenteconomy.resetmoney.ResetMoneyService resetMoney;
    public su.nightexpress.excellenteconomy.resetmoney.ResetMoneyService resetMoneyService(){return this.resetMoney;}
''');s=s.replace('        this.dropColumn(this.usersTable, "last_online");','        this.dropColumn(this.usersTable, "last_online");\n        this.resetMoney=new su.nightexpress.excellenteconomy.resetmoney.ResetMoneyService(this.plugin,this);\n        this.resetMoney.initialize();')
s=s.replace('        int period = this.config.getPurgePeriod();','        if(su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.hasActive())return;\n        int period = this.config.getPurgePeriod();')
s=s.replace('        DataColumns.clearCache();','        if(this.resetMoney!=null)this.resetMoney.close();\n        DataColumns.clearCache();')
s=s.replace('        this.addColumn(this.usersTable, DataColumns.forCurrency(currency));','''        if(su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.hasActive()){
            if(this.resetMoney==null||!this.resetMoney.columnExists(currency.getColumnName()))throw new su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.Fenced();
            DataColumns.forCurrency(currency);return;
        }
        this.addColumn(this.usersTable, DataColumns.forCurrency(currency));''')
# EE subclass intercepts all inherited mutation/save SQL execution paths; NightCore remains untouched.
extra='''
    private su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.Permit sqlFence(Object objects){
        if(objects instanceof CoinsUser user){user.getBalance().assertResetAliasCurrent();return su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.admit(java.util.List.of(user.getId()),false);}
        if(objects instanceof Collection<?> collection && !collection.isEmpty() && collection.stream().allMatch(o->o instanceof CoinsUser)){collection.forEach(o->((CoinsUser)o).getBalance().assertResetAliasCurrent());return su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.admit(collection.stream().map(o->((CoinsUser)o).getId()).toList(),false);}
        return su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.globalWrite();
    }
'''
for operation,stmt in [('insert','InsertStatement'),('update','UpdateStatement')]:
 for collection in [False,True]:
  typ='java.util.Collection<T>' if collection else 'T'
  args=f'Table table, {stmt}<T> statement, {typ} objects'
  calls='table,statement,objects'
  extra+=f'    @Override public <T>void {operation}({args}){{try(var gate=sqlFence(objects)){{super.{operation}({calls});}}}}\n'
  if operation=='update':extra+=f'    @Override public <T>void {operation}({args}, Wheres<T> wheres){{try(var gate=sqlFence(objects)){{super.{operation}({calls},wheres);}}}}\n'
for sig,call in [('Table table','table'),('Table table,Wheres<Object> wheres','table,wheres')]:extra+=f'    @Override public void delete({sig}){{try(var gate=sqlFence(null)){{super.delete({call});}}}}\n'
for collection in [False,True]:
 typ='java.util.Collection<T>' if collection else 'T'
 for where in [False,True]:
  sig=f'Table table,{typ} objects'+(',Wheres<T> wheres' if where else '')
  call='table,objects'+(',wheres' if where else '')
  extra+=f'    @Override public <T>void delete({sig}){{try(var gate=sqlFence(objects)){{super.delete({call});}}}}\n'
for sig,call,name in [('Table table','table','createTable'),('Table table,Column<?> column','table,column','addColumn'),('Table table,String... columns','table,columns','dropColumn')]:extra+=f'    @Override public void {name}({sig}){{try(var gate=sqlFence(null)){{super.{name}({call});}}}}\n'
s=s.rstrip()[:-1]+extra+'}\n';p.write_text(s)
p=src/(base+'currency/CurrencyManager.java');s=p.read_text()
s=s.replace('    private boolean        operationsAllowed;', '    private Thread resetRegistryBootstrapThread;\n    private boolean        operationsAllowed;')
s=s.replace('        FileUtil.findYamlFiles(this.getDirectory()).forEach(this::loadCurrency);', '        resetRegistryBootstrapThread=Thread.currentThread();\n        try{FileUtil.findYamlFiles(this.getDirectory()).forEach(this::loadCurrency);this.dataHandler.resetMoneyService().validateRestoredRegistry();}finally{resetRegistryBootstrapThread=null;}')
helper="""
    private su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.Permit resetRegistrationPermit(ExcellentCurrency currency){
        if(resetRegistryBootstrapThread==Thread.currentThread()&&su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.hasActive()){
            this.dataHandler.resetMoneyService().requireBootstrapCurrency(currency.getId(),currency.getColumnName());
            return su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.readonlyRegistryPermit();
        }
        return su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.globalWrite();
    }
"""
s=s.replace('    public boolean registerCurrency(@NonNull ExcellentCurrency currency) {',helper+'    public boolean registerCurrency(@NonNull ExcellentCurrency currency) {')

# Operation results deny before any original mutation, notification, or partial payment.
for method in ['give','remove','set','reset']:
 needle='public OperationResult '+method+'(@NonNull OperationContext context, @NonNull CoinsUser user,'
 s=wrap(s,needle,'        try(var resetPermit=su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.admit(java.util.List.of(user.getId()),true)){','        } catch(su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.Fenced denied){return OperationResult.FAILURE;}\n    ')
s=wrap(s,'public OperationResult giveAll(', '        try(var resetPermit=su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.globalWrite()){','        } catch(su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.Fenced denied){return OperationResult.FAILURE;}\n    ')
s=wrap(s,'public boolean send(', '        try(var resetPermit=su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.admit(java.util.List.of(sender.getUniqueId(),targetUser.getId()),true)){','        } catch(su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.Fenced denied){return false;}\n    ')
s=wrap(s,'public boolean exchange(', '        try(var resetPermit=su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.admit(java.util.List.of(player.getUniqueId()),true)){','        } catch(su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.Fenced denied){return false;}\n    ')
# Bulk reset's already queued lambda acquires the gate at execution, before disable/SQL/mutations.
s=s.replace('        this.plugin.runTaskAsync(() -> {\n            this.disableOperations();','        this.plugin.runTaskAsync(() -> {\n            try(var resetPermit=su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.globalWrite()){\n            this.disableOperations();')
s=s.replace('            this.allowOperations();\n        });','            this.allowOperations();\n            } catch(su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.Fenced denied){this.plugin.warn("Bulk reset blocked by retained money fence");}\n        });')
for method in ['public boolean registerCurrency(@NonNull ExcellentCurrency currency)','public boolean unregisterCurrency(@NonNull String id)']:
 s=wrap(s,method,('        try(var resetPermit=this.resetRegistrationPermit(currency)){' if 'registerCurrency(@NonNull ExcellentCurrency' in method else '        try(var resetPermit=su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.globalWrite()){'),'        } catch(su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.Fenced denied){return false;}\n    ')
p.write_text(s)
