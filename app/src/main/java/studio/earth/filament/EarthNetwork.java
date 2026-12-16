package studio.earth.filament;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.ProxyInfo;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;

final class EarthNetwork {
    static HttpURLConnection open(Context context,String address)throws IOException{
        URL url=new URL(address);
        ConnectivityManager manager=context.getSystemService(ConnectivityManager.class);
        ProxyInfo proxy=manager.getDefaultProxy();
        // Keep Android's per-URL proxy selection for PAC files and exclusions.
        // The default socket route also preserves per-app VPN routing.
        if(proxy==null || !android.net.Uri.EMPTY.equals(proxy.getPacFileUrl())
                || proxy.getHost()==null || proxy.getPort()<1)
            return (HttpURLConnection)url.openConnection();
        String host=url.getHost();
        boolean excluded=false;
        for(String entry:proxy.getExclusionList()){
            if(host.equalsIgnoreCase(entry) || (entry.startsWith("*.") &&
                    host.toLowerCase(java.util.Locale.ROOT).endsWith(entry.substring(1).toLowerCase(java.util.Locale.ROOT)))){
                excluded=true;
                break;
            }
        }
        Proxy route=excluded?Proxy.NO_PROXY:new Proxy(Proxy.Type.HTTP,
                InetSocketAddress.createUnresolved(proxy.getHost(),proxy.getPort()));
        return (HttpURLConnection)url.openConnection(route);
    }
}
