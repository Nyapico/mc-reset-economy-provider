package su.nightexpress.excellenteconomy.resetmoney;
import java.util.*;import java.math.BigDecimal;import java.nio.charset.StandardCharsets;
/** Immutable exact business operation identity. Caller/epoch must survive uncertain outcomes. */
public record WalletRequest(UUID tx,UUID player,String caller,String amount,String currency,UUID server,UUID epoch,String direction) {
 public WalletRequest {Objects.requireNonNull(tx);Objects.requireNonNull(player);Objects.requireNonNull(server);Objects.requireNonNull(epoch);if(caller==null||!caller.matches("[A-Za-z0-9_.:-]{1,128}")||currency==null||!currency.matches("[A-Za-z0-9_-]{1,64}")||!Set.of("DEBIT","CREDIT").contains(direction))throw new IllegalArgumentException("Invalid wallet identity");if(amount==null||amount.length()>80)throw new IllegalArgumentException("Invalid amount");BigDecimal v=new BigDecimal(amount);double d=v.doubleValue();if(v.signum()<0||!Double.isFinite(d)||BigDecimal.valueOf(d).compareTo(v)!=0||!v.stripTrailingZeros().toPlainString().equals(amount))throw new IllegalArgumentException("Exact nonnegative canonical decimal required");}
 public String requestSha(){return MoneySnapshot.sha(("EE-wallet-request/1\n"+tx+"\n"+player+"\n"+caller+"\n"+amount+"\n"+currency+"\n"+server+"\n"+epoch+"\n"+direction).getBytes(StandardCharsets.UTF_8));}
 public String run(){return "WALLET:"+requestSha();}
}
