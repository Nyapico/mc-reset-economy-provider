package su.nightexpress.excellenteconomy.resetmoney;
import java.util.*;import java.nio.charset.StandardCharsets;
public record MoneyProof(UUID player,UUID tx,String run,UUID server,UUID epoch,String role,String providerJarSha,String registrySha,String authoritySha,String semanticSha,byte[] frameBytes,String commitSha,String journalMode,int synchronous,String phase){
 public MoneyProof {frameBytes=frameBytes.clone();}
 public byte[] frameBytes(){return frameBytes.clone();}
 public String nightcoreJarSha(){return ResetMoneyService.NIGHTCORE_SHA;}
 public byte[] evidenceBytes(){return ("EE-retained-money/1\n"+player+"\n"+tx+"\n"+run+"\n"+server+"\n"+epoch+"\n"+role+"\n"+providerJarSha+"\n"+nightcoreJarSha()+"\n"+registrySha+"\n"+authoritySha+"\n"+semanticSha+"\n"+commitSha+"\n"+journalMode+"\n"+synchronous+"\n"+phase).getBytes(StandardCharsets.UTF_8);}
}
