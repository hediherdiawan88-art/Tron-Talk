package com.example.core.hybrid.nearby;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.wifi.WpsInfo;
import android.net.wifi.p2p.WifiP2pConfig;
import android.net.wifi.p2p.WifiP2pDevice;
import android.net.wifi.p2p.WifiP2pGroup;
import android.net.wifi.p2p.WifiP2pInfo;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.Locale;

/**
 * User-initiated Wi-Fi Direct group formation. It does not start a hotspot,
 * silently choose a peer, bypass Android's peer consent, remove an unrelated
 * existing group, or transmit audio. Once the group is formed, the confirmed
 * group-owner IP can be passed to the existing local PTT transport.
 * Stop discovery first; keep this adapter alive until explicit disconnect.
 */
public final class WifiDirectLink implements AutoCloseable {
    public static final class Connection {
        public final boolean groupOwner;
        public final String groupOwnerIp;
        Connection(boolean groupOwner,String ip){this.groupOwner=groupOwner;groupOwnerIp=ip;}
    }
    public interface Listener {
        void onConnection(Connection connection);
        void onStatus(String status);
        default void onDisconnected() {}
    }
    private enum IntentRole { HOST, JOIN }
    private static final long TIMEOUT_MS=45_000L;
    private final Context context;
    private final Listener listener;
    private final Handler main=new Handler(Looper.getMainLooper());
    private WifiP2pManager manager;
    private WifiP2pManager.Channel channel;
    private BroadcastReceiver receiver;
    private boolean receiverRegistered, closed, pending, established, querying, requestIssued, requestAccepted;
    private int generation;
    private IntentRole role;
    private String targetAddress, ownedGroupName, verifiedOwnerAddress;
    private boolean verifiedGroupOwner;
    private long deadline;

    public WifiDirectLink(Context context,Listener listener) {
        this.context=context.getApplicationContext();
        this.listener=listener;
    }

    public void host(){main.post(() -> begin(IntentRole.HOST,null));}
    /** Pass the device address of the peer the user selected in Wi-Fi Direct discovery. */
    public void join(String peerAddress){
        main.post(() -> {
            if(!validAddress(peerAddress)){
                listener.onStatus("Alamat peer Wi-Fi Direct tidak valid");return;
            }
            begin(IntentRole.JOIN,peerAddress.toLowerCase(Locale.US));
        });
    }
    private static boolean validAddress(String address) {
        return address!=null && address.matches("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}") &&
                !address.equalsIgnoreCase("02:00:00:00:00:00") &&
                !address.equalsIgnoreCase("00:00:00:00:00:00") &&
                !address.equalsIgnoreCase("ff:ff:ff:ff:ff:ff");
    }
    private boolean permissionGranted(){
        for(String permission:NearbyDiscovery.runtimePermissions(NearbyDiscovery.Transport.WIFI_DIRECT))
            if(context.checkSelfPermission(permission)!=PackageManager.PERMISSION_GRANTED)return false;
        return true;
    }
    private boolean active(int epoch){return !closed && generation==epoch && (pending || established);}

    private void begin(IntentRole requested,String address){
        if(closed)return;
        if(pending || established){
            listener.onStatus("Putuskan sesi Wi-Fi Direct terlebih dahulu");return;
        }
        if(!context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)){
            listener.onStatus("Perangkat tidak mendukung Wi-Fi Direct");return;
        }
        if(!permissionGranted()){
            listener.onStatus("Izin perangkat sekitar diperlukan");return;
        }
        releaseResources();
        manager=(WifiP2pManager)context.getSystemService(Context.WIFI_P2P_SERVICE);
        if(manager==null){listener.onStatus("Layanan Wi-Fi Direct tidak tersedia");return;}
        final int epoch=++generation;
        pending=true; requestIssued=false;requestAccepted=false;role=requested;targetAddress=address;
        try {
            channel=manager.initialize(context,main.getLooper(),() -> {
                if(active(epoch)) fail(epoch,"Kanal Wi-Fi Direct terputus");
            });
            if(channel==null){fail(epoch,"Kanal Wi-Fi Direct tidak tersedia");return;}
            receiver=new BroadcastReceiver(){
                @Override public void onReceive(Context ctx,Intent intent){
                    if(!active(epoch))return;
                    if(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION.equals(intent.getAction()))
                        inspectConnection(epoch);
                    if(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION.equals(intent.getAction()) &&
                            intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE,-1)==WifiP2pManager.WIFI_P2P_STATE_DISABLED)
                        fail(epoch,"Wi-Fi Direct dinonaktifkan");
                }
            };
            IntentFilter filter=new IntentFilter();
            filter.addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION);
            filter.addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION);
            if(Build.VERSION.SDK_INT>=33)context.registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED);
            else context.registerReceiver(receiver,filter);
            receiverRegistered=true;
            deadline=android.os.SystemClock.elapsedRealtime()+TIMEOUT_MS;
            // Never repurpose or remove a group active before this explicit request.
            manager.requestGroupInfo(channel,group -> {
                if(!active(epoch) || !pending)return;
                if(group!=null){fail(epoch,"Sudah ada grup Wi-Fi Direct; putuskan grup itu secara manual");return;}
                try {
                    WifiP2pManager.ActionListener action=new WifiP2pManager.ActionListener(){
                        @Override public void onSuccess(){
                            if(!active(epoch))return;
                            requestAccepted=true;
                            listener.onStatus("Permintaan Wi-Fi Direct diterima; menunggu grup terbentuk");
                            inspectConnection(epoch);
                        }
                        @Override public void onFailure(int reason){
                            fail(epoch,"Pembuatan/koneksi grup gagal ("+reason+")");
                        }
                    };
                    requestIssued=true;
                    if(role==IntentRole.HOST)manager.createGroup(channel,action);
                    else {
                        WifiP2pConfig config=new WifiP2pConfig();
                        config.deviceAddress=targetAddress;
                        config.groupOwnerIntent=0;
                        config.wps.setup=WpsInfo.PBC;
                        // Android handles any peer confirmation. No PIN bypass.
                        manager.connect(channel,config,action);
                    }
                } catch(RuntimeException e){fail(epoch,"Permintaan Wi-Fi Direct gagal: "+e.getClass().getSimpleName());}
            });
            listener.onStatus(requested==IntentRole.HOST?"Menyiapkan host Wi-Fi Direct":"Meminta bergabung ke peer Wi-Fi Direct");
            poll(epoch);
        } catch(RuntimeException e){fail(epoch,"Wi-Fi Direct gagal: "+e.getClass().getSimpleName());}
    }

    private void poll(int epoch){
        main.postDelayed(() -> {
            if(!active(epoch))return;
            if(pending && android.os.SystemClock.elapsedRealtime()>=deadline){
                // This only cancels our pending connection; never remove an unidentified group.
                cancelPending();
                fail(epoch,"Waktu pembentukan grup habis; cek konfirmasi Android dan dukungan perangkat");
                return;
            }
            inspectConnection(epoch);
            poll(epoch);
        },established?3000L:1000L);
    }

    private void inspectConnection(int epoch){
        if(!active(epoch) || !requestAccepted || manager==null || channel==null || querying)return;
        if(!permissionGranted()){fail(epoch,"Izin Wi-Fi Direct ditarik");return;}
        querying=true;
        try {
            manager.requestConnectionInfo(channel,info -> {
                if(!active(epoch)){querying=false;return;}
                if(info==null || !info.groupFormed || info.groupOwnerAddress==null){
                    querying=false;
                    if(established) fail(epoch,"Grup Wi-Fi Direct terputus");
                    return;
                }
                // Wait for a matching group description, not merely a successful request.
                try{
                    manager.requestGroupInfo(channel,group -> {
                        querying=false;
                        if(!active(epoch) || group==null)return;
                        finishConnection(epoch,info,group);
                    });
                } catch(RuntimeException e){querying=false;fail(epoch,"Informasi grup Wi-Fi Direct tidak dapat dibaca");}
            });
        } catch(RuntimeException e){querying=false;fail(epoch,"Status Wi-Fi Direct tidak dapat dibaca");}
    }

    private void finishConnection(int epoch,WifiP2pInfo info,WifiP2pGroup group){
        if(!active(epoch))return;
        boolean owner=info.isGroupOwner;
        if(owner!=group.isGroupOwner())return;
        String groupName=group.getNetworkName();
        if(groupName==null || groupName.isEmpty())return;
        String ownerAddress=ownerAddress(group);
        if(established) {
            if(!isVerifiedGroup(group))fail(epoch,"Grup Wi-Fi Direct berubah; sambungan aplikasi dihentikan");
            return;
        }
        if(role==IntentRole.HOST && !owner || role==IntentRole.JOIN &&
                (owner || ownerAddress==null || !ownerAddress.equalsIgnoreCase(targetAddress))){
            // A group not matching the selected role/peer must never get audio traffic.
            fail(epoch,"Grup tidak cocok dengan host/peer yang dipilih; periksa Wi-Fi Direct");
            return;
        }
        String ip=info.groupOwnerAddress.getHostAddress();
        if(ip==null || ip.isEmpty())return;
        ownedGroupName=groupName;
        verifiedOwnerAddress=ownerAddress;
        verifiedGroupOwner=owner;
        pending=false;established=true;
        listener.onStatus(owner?"Grup Wi-Fi Direct aktif sebagai host lokal":"Grup Wi-Fi Direct terhubung");
        listener.onConnection(new Connection(owner,ip));
    }
    private static String ownerAddress(WifiP2pGroup group) {
        WifiP2pDevice device=group.getOwner();
        return device==null?null:device.deviceAddress;
    }
    private boolean isVerifiedGroup(WifiP2pGroup group) {
        if(group==null || ownedGroupName==null || !ownedGroupName.equals(group.getNetworkName()) ||
                verifiedGroupOwner!=group.isGroupOwner())return false;
        if(verifiedGroupOwner)return true;
        String address=ownerAddress(group);
        return address!=null && verifiedOwnerAddress!=null && address.equalsIgnoreCase(verifiedOwnerAddress);
    }

    /** Only explicit user action removes the group verified for this adapter. */
    public void disconnect(){
        main.post(() -> {
            if(closed)return;
            if(pending){
                cancelPending();listener.onStatus("Permintaan Wi-Fi Direct dibatalkan");
                reset();return;
            }
            if(!established || manager==null || channel==null){
                listener.onStatus("Tidak ada grup Wi-Fi Direct yang dikelola aplikasi");reset();return;
            }
            final int epoch=generation;
            try {
                manager.requestGroupInfo(channel,group -> {
                    if(!active(epoch))return;
                    if(!isVerifiedGroup(group)){
                        listener.onStatus("Grup telah berubah; aplikasi tidak memutus grup lain");reset();return;
                    }
                    try {
                        manager.removeGroup(channel,new WifiP2pManager.ActionListener(){
                            @Override public void onSuccess(){
                                if(!active(epoch))return;
                                listener.onStatus("Grup Wi-Fi Direct diputus");reset();
                            }
                            @Override public void onFailure(int reason){
                                if(!active(epoch))return;
                                listener.onStatus("Grup tidak terputus ("+reason+"); putuskan dari pengaturan Android");
                            }
                        });
                    } catch(RuntimeException e){listener.onStatus("Putuskan grup dari pengaturan Android");}
                });
            } catch(RuntimeException e){listener.onStatus("Putuskan grup dari pengaturan Android");}
        });
    }
    private void cancelPending(){
        if(requestIssued && manager!=null && channel!=null)
            try{manager.cancelConnect(channel,null);}catch(RuntimeException ignored){}
    }
    private void fail(int epoch,String status){
        if(!active(epoch))return;
        listener.onStatus(status);
        reset();
    }
    private void reset(){
        boolean hadConnection=established;
        ++generation;pending=false;established=false;querying=false;requestIssued=false;requestAccepted=false;
        targetAddress=null;ownedGroupName=null;verifiedOwnerAddress=null;
        releaseResources();
        if(hadConnection && !closed) listener.onDisconnected();
    }
    private void releaseResources(){
        if(receiverRegistered && receiver!=null)
            try{context.unregisterReceiver(receiver);}catch(RuntimeException ignored){}
        receiverRegistered=false;receiver=null;
        if(channel!=null && Build.VERSION.SDK_INT>=27)
            try{channel.close();}catch(RuntimeException ignored){}
        channel=null;manager=null;
    }
    /** Lifecycle cleanup; cancel own pending request but never remove an existing group. */
    @Override public void close(){
        main.post(() -> {
            if(closed)return;
            if(pending)cancelPending();
            closed=true;reset();
        });
    }
}
