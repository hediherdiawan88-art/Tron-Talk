package com.example;

import com.example.core.hybrid.nearby.MeshRelay;
import org.junit.Test;
import java.util.Arrays;
import java.util.UUID;
import static org.junit.Assert.*;

public class HybridMeshRelayTest {
    private static final byte[] KEY=new byte[32], FOREIGN=new byte[32];
    static { Arrays.fill(KEY,(byte)21);Arrays.fill(FOREIGN,(byte)42); }
    private static final long NOW=123456789L;
    private static MeshRelay node(){return new MeshRelay(UUID.randomUUID(),KEY);}
    @Test public void relayDecrementsHopLimitAndDropsEchoes() {
        MeshRelay a=node(),b=node(),c=node(),d=node();
        byte[] packet=a.originate(MeshRelay.Kind.SHORT_CONTROL,new byte[]{1,2,3},1,NOW);
        MeshRelay.Result atB=b.receive(packet,NOW,true);
        assertNotNull(atB); assertArrayEquals(new byte[]{1,2,3},atB.getPayload());
        assertNotNull(atB.getForwardPacket());assertNull(b.receive(packet,NOW,true));
        assertNull(a.receive(atB.getForwardPacket(),NOW,true));
        MeshRelay.Result atC=c.receive(atB.getForwardPacket(),NOW,true);
        assertNotNull(atC);assertNull(atC.getForwardPacket());assertNull(c.receive(packet,NOW,true));
        // At hop limit zero a direct peer can receive, but cannot forward.
        MeshRelay.Result atD=d.receive(atB.getForwardPacket(),NOW,true);
        assertNotNull(atD);assertNull(atD.getForwardPacket());
    }
    @Test public void rejectsTamperingWrongRoomAndExpiredPackets() {
        MeshRelay a=node(), b=node(), foreign=new MeshRelay(UUID.randomUUID(),FOREIGN);
        byte[] packet=a.originate(MeshRelay.Kind.PEER_STATUS,new byte[]{4},2,NOW);
        byte[] copy=packet.clone();copy[10]^=1;
        assertNull(b.receive(copy,NOW,true));assertNull(foreign.receive(packet,NOW,true));
        assertNull(b.receive(packet,NOW+MeshRelay.MAX_AGE_MS+1,true));
        assertNull(b.receive(packet,NOW-5000L,true));
        assertNotNull(b.receive(packet,NOW,true));
        assertNull(b.receive(packet,NOW,true));
    }
    @Test public void relayOffAndFullCacheFailClosed() {
        MeshRelay a=node(),b=new MeshRelay(UUID.randomUUID(),KEY,1);
        byte[] first=a.originate(MeshRelay.Kind.SHORT_CONTROL,new byte[]{1},2,NOW);
        byte[] second=a.originate(MeshRelay.Kind.SHORT_CONTROL,new byte[]{2},2,NOW);
        MeshRelay.Result result=b.receive(first,NOW,false);
        assertNotNull(result);assertNull(result.getForwardPacket());
        assertNull(b.receive(second,NOW,true));
        assertNull(b.receive(first,NOW,true));
        // Once expired, cache capacity recovers and stale packets still fail.
        byte[] third=a.originate(MeshRelay.Kind.SHORT_CONTROL,new byte[]{3},2,NOW+20_000);
        assertNotNull(b.receive(third,NOW+20_000,true));
        assertNull(b.receive(first,NOW+20_000,true));
    }
    @Test(expected=IllegalArgumentException.class) public void rejectsShortKey(){
        new MeshRelay(UUID.randomUUID(),new byte[6]);
    }
    @Test(expected=IllegalArgumentException.class) public void rejectsOversizePayload(){
        node().originate(MeshRelay.Kind.SHORT_CONTROL,new byte[513],1,NOW);
    }
    @Test(expected=IllegalArgumentException.class) public void rejectsExcessiveHopLimit(){
        node().originate(MeshRelay.Kind.SHORT_CONTROL,new byte[]{1},9,NOW);
    }
}
