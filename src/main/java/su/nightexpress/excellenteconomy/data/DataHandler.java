package su.nightexpress.excellenteconomy.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.jspecify.annotations.NonNull;

import su.nightexpress.excellenteconomy.EconomyPlugin;
import su.nightexpress.excellenteconomy.api.currency.ExcellentCurrency;
import su.nightexpress.excellenteconomy.user.CoinsUser;
import su.nightexpress.excellenteconomy.user.data.CurrencySettings;
import su.nightexpress.excellenteconomy.user.data.CurrencySettingsSerializer;
import su.nightexpress.nightcore.db.AbstractDatabaseManager;
import su.nightexpress.nightcore.db.column.Column;
import su.nightexpress.nightcore.db.statement.condition.Operator;
import su.nightexpress.nightcore.db.statement.condition.Wheres;
import su.nightexpress.nightcore.db.statement.template.InsertStatement;
import su.nightexpress.nightcore.db.statement.template.SelectStatement;
import su.nightexpress.nightcore.db.statement.template.UpdateStatement;
import su.nightexpress.nightcore.db.table.Table;
import su.nightexpress.nightcore.user.data.UserDataSchema;
import su.nightexpress.nightcore.util.TimeUtil;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

public class DataHandler extends AbstractDatabaseManager<EconomyPlugin> implements UserDataSchema<CoinsUser> {

    public static final Gson GSON = new GsonBuilder().setPrettyPrinting()
        .registerTypeAdapter(CurrencySettings.class, new CurrencySettingsSerializer())
        .create();

    private final Table usersTable;
    private su.nightexpress.excellenteconomy.resetmoney.ResetMoneyService resetMoney;
    public su.nightexpress.excellenteconomy.resetmoney.ResetMoneyService resetMoneyService(){return this.resetMoney;}


    private boolean synchronizationActive; // A little helper to pause synchronization during operations disable

    public DataHandler(@NonNull EconomyPlugin plugin) {
        super(plugin);
        this.setSynchronizationActive(true);

        this.usersTable = Table.builder(this.getTablePrefix() + "_users")
            .withColumn(DataColumns.ID)
            .withColumn(DataColumns.USER_UUID)
            .withColumn(DataColumns.USER_NAME)
            .withColumn(DataColumns.USER_LAST_SEEN)
            .withColumn(DataColumns.USER_SETTINGS)
            .withColumn(DataColumns.USER_HIDE_FROM_TOPS)
            .build();
    }

    @Override
    protected void onInitialize() {
        this.createTable(this.usersTable);

        this.dropColumn(this.usersTable, "dateCreated");
        this.dropColumn(this.usersTable, "last_online");
        this.resetMoney=new su.nightexpress.excellenteconomy.resetmoney.ResetMoneyService(this.plugin,this);
        this.resetMoney.initialize();
    }

    @Override
    protected void onClose() {
        if(this.resetMoney!=null)this.resetMoney.close();
        DataColumns.clearCache();
    }

    @Override
    public void onPurge() {
        if(su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.hasActive())return;
        int period = this.config.getPurgePeriod();
        long deadline = TimeUtil.toEpochMillis(TimeUtil.getCurrentDateTime().minusDays(period));

        this.delete(this.usersTable, Wheres.where(DataColumns.USER_LAST_SEEN, Operator.SMALLER, o -> deadline));
    }

    @Override
    public void onSynchronize() {
        // Do not synchronize data if operations are disabled to prevent data loss/clash.
        if (this.getDatabaseType() == su.nightexpress.nightcore.db.config.DatabaseType.SQLITE) return;
        if (!this.synchronizationActive) return;

        this.synchronizer.syncAll();
    }

    public void onCurrencyRegister(@NonNull ExcellentCurrency currency) {
        this.addCurrencyColumn(currency);
    }

    public void onCurrencyUnload(@NonNull ExcellentCurrency currency) {
        DataColumns.uncacheCurrency(currency);
    }

    public void setSynchronizationActive(boolean synchronizationActive) {
        this.synchronizationActive = synchronizationActive;
    }

    public void addCurrencyColumn(@NonNull ExcellentCurrency currency) {
        if(su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.hasActive()){
            if(this.resetMoney==null||!this.resetMoney.columnExists(currency.getColumnName()))throw new su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.Fenced();
            DataColumns.forCurrency(currency);return;
        }
        this.addColumn(this.usersTable, DataColumns.forCurrency(currency));
    }

    @Override
    @NonNull
    public Table getUsersTable() {
        return this.usersTable;
    }

    @Override
    @NonNull
    public Column<UUID> getUserIdColumn() {
        return DataColumns.USER_UUID;
    }

    @Override
    @NonNull
    public Column<String> getUserNameColumn() {
        return DataColumns.USER_NAME;
    }

    @Override
    @NonNull
    public SelectStatement<CoinsUser> getUserSelectStatement() {
        return DataQueries.userSelect();
    }

    @Override
    @NonNull
    public InsertStatement<CoinsUser> getUserInsertStatement() {
        return DataQueries.userInsert();
    }

    @Override
    @NonNull
    public UpdateStatement<CoinsUser> getUserUpdateStatement() {
        return DataQueries.userUpdate();
    }

    @Override
    @NonNull
    public UpdateStatement<CoinsUser> getUserTinyUpdateStatement() {
        return DataQueries.userTinyUpdate();
    }

    public void resetBalances(@NonNull ExcellentCurrency currency) {
        this.resetBalances(Set.of(currency));
    }

    public void resetBalances(@NonNull Collection<ExcellentCurrency> currencies) {
        UpdateStatement.Builder<Object> builder = UpdateStatement.builder();

        for (ExcellentCurrency currency : currencies) {
            builder.setDouble(DataColumns.forCurrency(currency), o -> currency.getStartValue());
        }

        this.update(this.usersTable, builder.build(), currencies);
    }

    private su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.Permit sqlFence(Object objects){
        if(objects instanceof CoinsUser user){user.getBalance().assertResetAliasCurrent();return su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.admit(java.util.List.of(user.getId()),false);}
        if(objects instanceof Collection<?> collection && !collection.isEmpty() && collection.stream().allMatch(o->o instanceof CoinsUser)){collection.forEach(o->((CoinsUser)o).getBalance().assertResetAliasCurrent());return su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.admit(collection.stream().map(o->((CoinsUser)o).getId()).toList(),false);}
        return su.nightexpress.excellenteconomy.resetmoney.ResetMoneyFence.GLOBAL.globalWrite();
    }
    @Override public <T>void insert(Table table, InsertStatement<T> statement, T objects){try(var gate=sqlFence(objects)){super.insert(table,statement,objects);}}
    @Override public <T>void insert(Table table, InsertStatement<T> statement, java.util.Collection<T> objects){try(var gate=sqlFence(objects)){super.insert(table,statement,objects);}}
    @Override public <T>void update(Table table, UpdateStatement<T> statement, T objects){try(var gate=sqlFence(objects)){super.update(table,statement,objects);}}
    @Override public <T>void update(Table table, UpdateStatement<T> statement, T objects, Wheres<T> wheres){try(var gate=sqlFence(objects)){super.update(table,statement,objects,wheres);}}
    @Override public <T>void update(Table table, UpdateStatement<T> statement, java.util.Collection<T> objects){try(var gate=sqlFence(objects)){super.update(table,statement,objects);}}
    @Override public <T>void update(Table table, UpdateStatement<T> statement, java.util.Collection<T> objects, Wheres<T> wheres){try(var gate=sqlFence(objects)){super.update(table,statement,objects,wheres);}}
    @Override public void delete(Table table){try(var gate=sqlFence(null)){super.delete(table);}}
    @Override public void delete(Table table,Wheres<Object> wheres){try(var gate=sqlFence(null)){super.delete(table,wheres);}}
    @Override public <T>void delete(Table table,T objects){try(var gate=sqlFence(objects)){super.delete(table,objects);}}
    @Override public <T>void delete(Table table,T objects,Wheres<T> wheres){try(var gate=sqlFence(objects)){super.delete(table,objects,wheres);}}
    @Override public <T>void delete(Table table,java.util.Collection<T> objects){try(var gate=sqlFence(objects)){super.delete(table,objects);}}
    @Override public <T>void delete(Table table,java.util.Collection<T> objects,Wheres<T> wheres){try(var gate=sqlFence(objects)){super.delete(table,objects,wheres);}}
    @Override public void createTable(Table table){try(var gate=sqlFence(null)){super.createTable(table);}}
    @Override public void addColumn(Table table,Column<?> column){try(var gate=sqlFence(null)){super.addColumn(table,column);}}
    @Override public void dropColumn(Table table,String... columns){try(var gate=sqlFence(null)){super.dropColumn(table,columns);}}
}
