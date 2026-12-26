package com.example.core.hybrid.nearby;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.wifi.aware.*;
import android.net.wifi.p2p.*;
import android.os.*;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Explicit opt-in discovery pilot. Only discovers nearby devices; does NOT establish
 * a voice link, alter the active hotspot, or choose Internet fallback. Stop when the
 * user leaves the discovery screen. Exactly one discovery technology is active at
 * a time, because many chipsets cannot run NAN/P2P/SoftAP concurrently.
 */
public final class NearbyDiscovery implements AutoCloseable {
    public enum Transport { BLE, AWARE, WIFI_DIRECT }

    public static final class Capabilities {
        public final boolean bleSupported, wifiAwareSupported, wifiAwareAvailable, wifiDirectSupported;
        Capabilities(boolean ble, boolean aware, boolean available, boolean direct) {
            bleSupported=ble; wifiAwareSupported=aware; wifiAwareAvailable=available;
            wifiDirectSupported=direct;
        }
        public boolean supports(Transport transport) {
            switch (transport) {
                case BLE: return bleSupported;
                case AWARE: return wifiAwareSupported && wifiAwareAvailable;
                case WIFI_DIRECT: return wifiDirectSupported;
                default: return false;
            }
        }
    }

    public static final class Peer {
        public final Transport transport;
        /** Ephemeral identifier; never log, store or upload it. */
        public final String identifier;
        public final String displayName;
        /** BLE only; MIN_VALUE indicates unknown. Not an estimate of distance. */
        public final int rssi;
        /** Wi-Fi Direct peer listing doesn't identify application membership. */
        public final boolean tronTalkAdvertised;
        Peer(Transport transport, String identifier, String name, int rssi, boolean advertised) {
            this.transport=transport; this.identifier=identifier;
            displayName=name; this.rssi=rssi; tronTalkAdvertised=advertised;
        }
    }

    public interface Listener {
        void onPeer(Peer peer);
        void onStatus(Transport transport, String status);
    }

    // App service identifier, not device-unique. Tokens rotate at discovery start.
    private static final ParcelUuid BLE_SERVICE = new ParcelUuid(UUID.fromString("730183f4-b4df-4b3a-94ff-93c74771f69b"));
    private static final String AWARE_SERVICE = "TronTalk-Nearby";
    private static final byte VERSION = 1;
    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private int generation;
    private Transport active;
    private BluetoothLeScanner scanner;
    private BluetoothLeAdvertiser advertiser;
    private ScanCallback scanCallback;
    private AdvertiseCallback advertiseCallback;
    private WifiAwareSession awareSession;
    private PublishDiscoverySession publishSession;
    private SubscribeDiscoverySession subscribeSession;
    private WifiP2pManager p2pManager;
    private WifiP2pManager.Channel p2pChannel;
    private BroadcastReceiver p2pReceiver;
    private boolean p2pReceiverRegistered;
    private boolean closed;
    private static final long DISCOVERY_TIMEOUT_MS=90_000L;

    public NearbyDiscovery(Context context, Listener listener) {
        this.context=context.getApplicationContext();
        this.listener=listener;
    }

    public static Capabilities capabilities(Context context) {
        PackageManager pm=context.getPackageManager();
        boolean ble=pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE);
        boolean aware=Build.VERSION.SDK_INT>=26 && pm.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE);
        boolean available=false;
        if(aware) {
            try {
                WifiAwareManager manager=(WifiAwareManager)context.getSystemService(Context.WIFI_AWARE_SERVICE);
                available=manager!=null && manager.isAvailable();
            } catch(RuntimeException ignored) {}
        }
        return new Capabilities(ble,aware,available,pm.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT));
    }

    /** Runtime permissions ONLY. Request them in UI, before start(). */
    public static String[] runtimePermissions(Transport transport) {
        if(transport==Transport.BLE) {
            if(Build.VERSION.SDK_INT>=31)
                return new String[]{Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT};
            return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        }
        return Build.VERSION.SDK_INT>=33
            ? new String[]{Manifest.permission.NEARBY_WIFI_DEVICES}
            : new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
    }

    public List<String> missingPermissions(Transport transport) {
        List<String> missing=new ArrayList<>();
        for(String permission:runtimePermissions(transport)) {
            if(context.checkSelfPermission(permission)!=PackageManager.PERMISSION_GRANTED)
                missing.add(permission);
        }
        return missing;
    }

    /** Call from the user-facing screen following a deliberate selection. */
    public void start(Transport transport) {
        main.post(() -> {
            if(closed) return;
            stopInternal(false);
            if(!missingPermissions(transport).isEmpty()) {
                listener.onStatus(transport,"Izin perangkat sekitar diperlukan");
                return;
            }
            if(!capabilities(context).supports(transport)) {
                listener.onStatus(transport,"Tidak didukung atau radio sedang tidak tersedia");
                return;
            }
            active=transport;
            int epoch=++generation;
            byte[] token=new byte[9];
            new SecureRandom().nextBytes(token);
            token[0]=VERSION;
            try {
                switch(transport) {
                    case BLE: startBle(epoch,token); break;
                    case AWARE: startAware(epoch,token); break;
                    case WIFI_DIRECT: startDirect(epoch); break;
                }
            } catch(RuntimeException e) {
                listener.onStatus(transport,"Discovery gagal: "+e.getClass().getSimpleName());
                stopInternal(false);
            }
            main.postDelayed(() -> {
                if(valid(epoch)) {
                    listener.onStatus(transport,"Pencarian selesai (90 detik)");
                    stopInternal(false);
                }
            },DISCOVERY_TIMEOUT_MS);
        });
    }

    public void stop() { main.post(() -> stopInternal(true)); }
    @Override public void close() { main.post(() -> { closed=true; stopInternal(false); }); }
    private boolean valid(int epoch) { return !closed && active!=null && generation==epoch; }
    private void status(int epoch, Transport transport, String message) {
        main.post(() -> { if(valid(epoch)) listener.onStatus(transport,message); });
    }
    private void peer(int epoch, Peer peer) {
        main.post(() -> { if(valid(epoch)) listener.onPeer(peer); });
    }

    private static String tokenId(byte[] token) {
        if(token==null || token.length!=9 || token[0]!=VERSION) return null;
        StringBuilder sb=new StringBuilder(16);
        char[] hex="0123456789abcdef".toCharArray();
        for(int i=1;i<token.length;i++) {
            sb.append(hex[(token[i]&0xff)>>>4]);
            sb.append(hex[token[i]&0xf]);
        }
        return sb.toString();
    }

    private void startBle(int epoch, byte[] token) {
        BluetoothManager manager=(BluetoothManager)context.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter=manager==null?null:manager.getAdapter();
        if(adapter==null || !adapter.isEnabled()) {
            listener.onStatus(Transport.BLE,"Aktifkan Bluetooth secara manual");
            stopInternal(false);
            return;
        }
        scanner=adapter.getBluetoothLeScanner();
        advertiser=adapter.getBluetoothLeAdvertiser();
        if(scanner==null) {
            listener.onStatus(Transport.BLE,"Pemindai BLE tidak tersedia");
            stopInternal(false);
            return;
        }
        scanCallback=new ScanCallback() {
            @Override public void onScanResult(int callbackType, ScanResult result) {
                ScanRecord record=result.getScanRecord();
                if(record==null) return;
                String id=tokenId(record.getServiceData(BLE_SERVICE));
                if(id==null || id.equals(tokenId(token))) return;
                peer(epoch,new Peer(Transport.BLE,id,"Tron Talk "+id.substring(0,4),result.getRssi(),true));
            }
            @Override public void onScanFailed(int errorCode) {
                status(epoch,Transport.BLE,"Pemindaian BLE gagal ("+errorCode+")");
            }
        };
        ScanFilter filter=new ScanFilter.Builder()
                .setServiceData(BLE_SERVICE,new byte[]{VERSION},new byte[]{(byte)0xff}).build();
        ScanSettings settings=new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build();
        scanner.startScan(java.util.Collections.singletonList(filter),settings,scanCallback);
        listener.onStatus(Transport.BLE,"Memindai iklan BLE Tron Talk; belum terhubung suara");
        if(advertiser==null || !adapter.isMultipleAdvertisementSupported()) {
            listener.onStatus(Transport.BLE,"Hanya mode pindai; perangkat tidak mendukung iklan BLE");
            return;
        }
        advertiseCallback=new AdvertiseCallback() {
            @Override public void onStartSuccess(AdvertiseSettings settingsInEffect) {
                status(epoch,Transport.BLE,"Menemukan dan mengiklankan ID sementara; bukan suara BLE");
            }
            @Override public void onStartFailure(int errorCode) {
                status(epoch,Transport.BLE,"Iklan BLE gagal ("+errorCode+"); pindai tetap aktif");
            }
        };
        advertiser.startAdvertising(
                new AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER)
                        .setConnectable(false).setTimeout((int)DISCOVERY_TIMEOUT_MS).build(),
                new AdvertiseData.Builder().addServiceData(BLE_SERVICE, token).build(),
                advertiseCallback);
    }

    private void startAware(int epoch, byte[] token) {
        if(Build.VERSION.SDK_INT<26) return;
        WifiAwareManager manager=(WifiAwareManager)context.getSystemService(Context.WIFI_AWARE_SERVICE);
        if(manager==null || !manager.isAvailable()) {
            listener.onStatus(Transport.AWARE,"Wi-Fi Aware tidak tersedia saat ini");
            stopInternal(false); return;
        }
        manager.attach(new AttachCallback() {
            @Override public void onAttached(WifiAwareSession session) {
                if(!valid(epoch)) { session.close(); return; }
                awareSession=session;
                PublishConfig pub=new PublishConfig.Builder().setServiceName(AWARE_SERVICE)
                        .setServiceSpecificInfo(token).setPublishType(PublishConfig.PUBLISH_TYPE_UNSOLICITED).build();
                SubscribeConfig sub=new SubscribeConfig.Builder().setServiceName(AWARE_SERVICE)
                        .setSubscribeType(SubscribeConfig.SUBSCRIBE_TYPE_PASSIVE).build();
                try {
                    session.publish(pub,new DiscoverySessionCallback(){
                        @Override public void onPublishStarted(PublishDiscoverySession session) {
                            if(!valid(epoch)) { session.close(); return; }
                            publishSession=session;
                            status(epoch,Transport.AWARE,"Iklan NAN aktif; belum ada data path/voice");
                        }
                        @Override public void onSessionConfigFailed() {
                            status(epoch,Transport.AWARE,"Publikasi NAN tidak tersedia");
                        }
                    },main);
                    session.subscribe(sub,new DiscoverySessionCallback(){
                        @Override public void onSubscribeStarted(SubscribeDiscoverySession session) {
                            if(!valid(epoch)) { session.close(); return; }
                            subscribeSession=session;
                            status(epoch,Transport.AWARE,"Penemuan NAN aktif; belum terhubung suara");
                        }
                        @Override public void onServiceDiscovered(PeerHandle handle, byte[] info, List<byte[]> filters) {
                            String id=tokenId(info);
                            if(id!=null && !id.equals(tokenId(token)))
                                peer(epoch,new Peer(Transport.AWARE,id,"Tron Talk "+id.substring(0,4),Integer.MIN_VALUE,true));
                        }
                        @Override public void onSessionConfigFailed() {
                            status(epoch,Transport.AWARE,"Subscribe NAN gagal; kapasitas chipset mungkin penuh");
                        }
                    },main);
                } catch(RuntimeException e) {
                    status(epoch,Transport.AWARE,"Discovery NAN gagal: "+e.getClass().getSimpleName());
                }
            }
            @Override public void onAttachFailed() {
                status(epoch,Transport.AWARE,"Attach NAN gagal; cek dukungan radio/hotspot");
            }
        },main);
        listener.onStatus(Transport.AWARE,"Memulai Wi-Fi Aware (pilot discovery)");
    }

    private void startDirect(int epoch) {
        p2pManager=(WifiP2pManager)context.getSystemService(Context.WIFI_P2P_SERVICE);
        if(p2pManager==null) {
            listener.onStatus(Transport.WIFI_DIRECT,"Wi-Fi Direct tidak tersedia");
            stopInternal(false); return;
        }
        p2pChannel=p2pManager.initialize(context,main.getLooper(),() -> {
            status(epoch,Transport.WIFI_DIRECT,"Kanal Wi-Fi Direct putus");
        });
        if(p2pChannel==null) {
            listener.onStatus(Transport.WIFI_DIRECT,"Tidak dapat membuka kanal Wi-Fi Direct");
            stopInternal(false);return;
        }
        final WifiP2pManager manager=p2pManager;
        final WifiP2pManager.Channel channel=p2pChannel;
        p2pReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent intent) {
                if(!valid(epoch)) return;
                if(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION.equals(intent.getAction())) {
                    try {
                        manager.requestPeers(channel, peers -> {
                            if(!valid(epoch)) return;
                            for(WifiP2pDevice device:peers.getDeviceList()) {
                                if(device.deviceAddress==null || device.deviceAddress.isEmpty()) continue;
                                String name=device.deviceName==null || device.deviceName.isEmpty()?"Perangkat Wi-Fi Direct":device.deviceName;
                                // Device name/address is local-only and never an authenticated Tron Talk identity.
                                peer(epoch,new Peer(Transport.WIFI_DIRECT,device.deviceAddress,name,Integer.MIN_VALUE,false));
                            }
                        });
                    } catch(RuntimeException e) {
                        status(epoch,Transport.WIFI_DIRECT,"Daftar peer tidak tersedia");
                    }
                }
            }
        };
        IntentFilter filter=new IntentFilter(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION);
        if(Build.VERSION.SDK_INT>=33) context.registerReceiver(p2pReceiver,filter,Context.RECEIVER_NOT_EXPORTED);
        else context.registerReceiver(p2pReceiver,filter);
        p2pReceiverRegistered=true;
        manager.discoverPeers(channel,new WifiP2pManager.ActionListener() {
            @Override public void onSuccess() {
                status(epoch,Transport.WIFI_DIRECT,"Pencarian peer aktif; bukan koneksi suara");
            }
            @Override public void onFailure(int reason) {
                status(epoch,Transport.WIFI_DIRECT,"Pencarian Wi-Fi Direct gagal ("+reason+")");
            }
        });
    }

    private void stopInternal(boolean notify) {
        Transport previous=active;
        ++generation;
        active=null;
        if(scanner!=null && scanCallback!=null)
            try { scanner.stopScan(scanCallback); } catch(RuntimeException ignored) {}
        if(advertiser!=null && advertiseCallback!=null)
            try { advertiser.stopAdvertising(advertiseCallback); } catch(RuntimeException ignored) {}
        scanner=null; advertiser=null; scanCallback=null; advertiseCallback=null;
        if(Build.VERSION.SDK_INT>=26) {
            if(publishSession!=null) try { publishSession.close(); } catch(RuntimeException ignored) {}
            if(subscribeSession!=null) try { subscribeSession.close(); } catch(RuntimeException ignored) {}
            if(awareSession!=null) try { awareSession.close(); } catch(RuntimeException ignored) {}
        }
        awareSession=null; publishSession=null; subscribeSession=null;
        if(p2pManager!=null && p2pChannel!=null) {
            try { p2pManager.stopPeerDiscovery(p2pChannel,null); } catch(RuntimeException ignored) {}
            if(Build.VERSION.SDK_INT>=27) try { p2pChannel.close(); } catch(RuntimeException ignored) {}
        }
        p2pManager=null; p2pChannel=null;
        if(p2pReceiverRegistered && p2pReceiver!=null) {
            try { context.unregisterReceiver(p2pReceiver); } catch(RuntimeException ignored) {}
        }
        p2pReceiver=null; p2pReceiverRegistered=false;
        if(notify && previous!=null) listener.onStatus(previous,"Discovery dihentikan");
    }
}
