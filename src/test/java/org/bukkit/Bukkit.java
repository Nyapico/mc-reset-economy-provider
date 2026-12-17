package org.bukkit;
import org.bukkit.plugin.PluginManager;import org.bukkit.entity.Player;import org.bukkit.command.CommandSender;import java.util.*;import java.lang.reflect.*;
public final class Bukkit {
 public static int events;
 public static PluginManager getPluginManager(){return (PluginManager)Proxy.newProxyInstance(Bukkit.class.getClassLoader(),new Class[]{PluginManager.class},(p,m,a)->{if(m.getName().equals("callEvent"))events++;return null;});}
 public static OfflinePlayer getOfflinePlayer(UUID id){return (OfflinePlayer)Proxy.newProxyInstance(Bukkit.class.getClassLoader(),new Class[]{OfflinePlayer.class},(p,m,a)->m.getName().equals("getUniqueId")?id:m.getReturnType()==boolean.class?false:null);}
 public static Player getPlayer(UUID id){return null;}
 public static java.util.logging.Logger getLogger(){return java.util.logging.Logger.getLogger("money-fixture");}
 public static Server getServer(){return null;}
 public static boolean isPrimaryThread(){return false;}
}
