package su.nightexpress.excellenteconomy.resetmoney;
import java.util.*;import java.nio.charset.StandardCharsets;
public record WalletProof(UUID tx,UUID player,String caller,String amount,String currency,UUID server,UUID epoch,String direction,String providerJarSha,String authoritySha,String registrySha,String beforeBalance,String afterBalance,String commitSha,byte[] frameBytes,String status,String journal,int synchronous) {
 public WalletProof{frameBytes=frameBytes.clone();}
 @Override public byte[] frameBytes(){return frameBytes.clone();}
 public String nightcoreJarSha(){return ResetMoneyService.NIGHTCORE_SHA;}
 public byte[] commitPayloadBytes(){String request=new WalletRequest(tx,player,caller,amount,currency,server,epoch,direction).requestSha();return ("EE-wallet-commit/1\n"+request+"\n"+providerJarSha+"\n"+authoritySha+"\n"+registrySha+"\n"+beforeBalance+"\n"+afterBalance+"\n"+MoneySnapshot.sha(frameBytes)+"\n"+status+"\n"+journal+"\n"+synchronous).getBytes(StandardCharsets.UTF_8);}
 public byte[] evidenceBytes(){return ("EE-wallet-proof/1\n"+tx+"\n"+player+"\n"+caller+"\n"+amount+"\n"+currency+"\n"+server+"\n"+epoch+"\n"+direction+"\n"+providerJarSha+"\n"+nightcoreJarSha()+"\n"+authoritySha+"\n"+registrySha+"\n"+beforeBalance+"\n"+afterBalance+"\n"+commitSha+"\n"+MoneySnapshot.sha(frameBytes)+"\n"+status+"\n"+journal+"\n"+synchronous).getBytes(StandardCharsets.UTF_8);}
}
