package com.example.core.hybrid.nearby;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.*;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.*;

/**
 * Experimental application-layer relay primitive for SHORT control messages.
 * No Android transport, automatic multi-radio bridging, floor arbitration,
 * voice forwarding, encryption, geolocation, or membership is implied.
 * A future caller must provide an authenticated group key from a secure
 * handshake; NEVER derive this key directly from a six-digit room PIN.
 *
 * Each consenting relay authenticates a bounded envelope, suppresses duplicate
 * origin/sequence IDs, decreases its hop limit, and returns at most one copy
 * for transport-specific fanout. An authenticated group member can read and
 * alter packets; don't use for confidential content until E2E encryption exists.
 */
public final class MeshRelay {
    private static final int MAGIC=0x54524d32; // TRM2; independent of v1 voice packets
    private static final int TAG_BYTES=32;
    private static final int MAX_BYTES=512;
    public static final int MAX_HOPS=8;
    public static final long MAX_AGE_MS=15_000L;
    private static final long ALLOWED_CLOCK_SKEW_MS=2000L;
    public static final int DEFAULT_SEEN_LIMIT=4096;
    private final UUID self;
    private final SecretKeySpec key;
    private final int seenLimit;
    private final Map<Id,Long> seen=new HashMap<>();
    private long sequence;

    public enum Kind { PEER_STATUS(1), SHORT_CONTROL(2);
        final int code; Kind(int code){this.code=code;}
        static Kind from(int code) {
            for(Kind k:values()) if(k.code==code) return k;
            return null;
        }
    }

    private static final class Id {
        final UUID origin;
        final long sequence;
        Id(UUID origin,long seq){this.origin=origin;this.sequence=seq;}
        @Override public boolean equals(Object o) {
            return o instanceof Id && origin.equals(((Id)o).origin) && sequence==((Id)o).sequence;
        }
        @Override public int hashCode(){return Objects.hash(origin,sequence);}
    }

    private static final class Envelope {
        UUID origin;
        long sequence;
        long timestamp;
        int remaining;
        Kind kind;
        byte[] payload;
    }

    /** Accepted messages may be delivered locally; forwardPacket null means stop here. */
    public static final class Result {
        private final UUID origin;
        private final long sequence;
        private final Kind kind;
        private final byte[] payload, forwardPacket;
        private Result(Envelope e,byte[] forward) {
            origin=e.origin;sequence=e.sequence;kind=e.kind;payload=e.payload.clone();
            forwardPacket=forward==null?null:forward.clone();
        }
        public UUID getOrigin(){return origin;}
        public long getSequence(){return sequence;}
        public Kind getKind(){return kind;}
        public byte[] getPayload(){return payload.clone();}
        public byte[] getForwardPacket(){return forwardPacket==null?null:forwardPacket.clone();}
    }

    public MeshRelay(UUID self,byte[] authenticatedGroupKey) {
        this(self,authenticatedGroupKey,DEFAULT_SEEN_LIMIT);
    }
    /** Bounded cache, fails closed when saturated instead of evicting live IDs. */
    public MeshRelay(UUID self,byte[] authenticatedGroupKey,int seenLimit) {
        this.self=Objects.requireNonNull(self);
        if(authenticatedGroupKey==null || authenticatedGroupKey.length!=32)
            throw new IllegalArgumentException("32-byte authenticated session key required");
        if(seenLimit<1 || seenLimit>DEFAULT_SEEN_LIMIT)
            throw new IllegalArgumentException("invalid seen limit");
        key=new SecretKeySpec(authenticatedGroupKey.clone(),"HmacSHA256");
        this.seenLimit=seenLimit;
    }

    /**
     * Build a signed local control packet. The supplied hop limit counts how many
     * additional relays may forward it after the first direct recipient; zero
     * allows a direct recipient only. Returns null if the replay window is full.
     */
    public synchronized byte[] originate(Kind kind,byte[] payload,int hops,long nowMs) {
        Objects.requireNonNull(kind); Objects.requireNonNull(payload);
        if(payload.length==0 || payload.length>MAX_BYTES || hops<0 || hops>MAX_HOPS ||
                nowMs<0 || nowMs>Long.MAX_VALUE-MAX_AGE_MS-ALLOWED_CLOCK_SKEW_MS)
            throw new IllegalArgumentException("invalid mesh payload, time or hop limit");
        purge(nowMs);
        if(seen.size()>=seenLimit || sequence==Long.MAX_VALUE) return null;
        Envelope e=new Envelope();
        e.origin=self;e.sequence=++sequence;e.timestamp=nowMs;e.remaining=hops;
        e.kind=kind;e.payload=payload.clone();
        seen.put(new Id(e.origin,e.sequence),deadline(e.timestamp));
        return encode(e);
    }

    /**
     * Authenticates origin metadata + payload + remaining hops. Returns null for
     * foreign group, expired, malformed, over-limit, duplicate and own echoes.
     * Forward only the returned packet on links OTHER than ingress. Link-level
     * authorization and fanout are responsibilities of callers.
     */
    public synchronized Result receive(byte[] packet,long nowMs,boolean relayEnabled) {
        if(nowMs<0 || nowMs>Long.MAX_VALUE-MAX_AGE_MS-ALLOWED_CLOCK_SKEW_MS) return null;
        purge(nowMs);
        Envelope e=decode(packet);
        if(e==null || self.equals(e.origin) || e.timestamp>nowMs+ALLOWED_CLOCK_SKEW_MS ||
                nowMs-e.timestamp>MAX_AGE_MS) return null;
        Id id=new Id(e.origin,e.sequence);
        if(seen.containsKey(id) || seen.size()>=seenLimit) return null;
        seen.put(id,deadline(e.timestamp));
        byte[] forward=null;
        if(relayEnabled && e.remaining>0) {
            e.remaining--;
            forward=encode(e);
        }
        return new Result(e,forward);
    }

    /** Caller should close/drop object on leaving a room, retaining no history. */
    private void purge(long nowMs) {
        seen.entrySet().removeIf(entry -> entry.getValue()<nowMs);
    }
    private static long deadline(long age) {
        return age+MAX_AGE_MS+ALLOWED_CLOCK_SKEW_MS;
    }
    private byte[] encode(Envelope e) {
        try {
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            DataOutputStream out=new DataOutputStream(bytes);
            out.writeInt(MAGIC);
            out.writeLong(e.origin.getMostSignificantBits());
            out.writeLong(e.origin.getLeastSignificantBits());
            out.writeLong(e.sequence);
            out.writeLong(e.timestamp);
            out.writeByte(e.remaining);
            out.writeByte(e.kind.code);
            out.writeShort(e.payload.length);
            out.write(e.payload);
            out.flush();
            byte[] body=bytes.toByteArray();
            bytes.write(tag(body));
            return bytes.toByteArray();
        } catch(IOException impossible) { throw new AssertionError(impossible); }
    }
    private Envelope decode(byte[] packet) {
        int headerSize=4+16+8+8+1+1+2;
        if(packet==null || packet.length<headerSize+1+TAG_BYTES ||
                packet.length>headerSize+MAX_BYTES+TAG_BYTES) return null;
        int bodySize=packet.length-TAG_BYTES;
        byte[] body=Arrays.copyOf(packet,bodySize);
        if(!MessageDigest.isEqual(tag(body),Arrays.copyOfRange(packet,bodySize,packet.length))) return null;
        try {
            DataInputStream in=new DataInputStream(new ByteArrayInputStream(body));
            if(in.readInt()!=MAGIC) return null;
            Envelope e=new Envelope();
            e.origin=new UUID(in.readLong(),in.readLong());
            e.sequence=in.readLong();
            e.timestamp=in.readLong();
            e.remaining=in.readUnsignedByte();
            e.kind=Kind.from(in.readUnsignedByte());
            int len=in.readUnsignedShort();
            if(e.sequence<=0 || e.timestamp<0 || e.timestamp>Long.MAX_VALUE-MAX_AGE_MS-ALLOWED_CLOCK_SKEW_MS ||
                    e.remaining>MAX_HOPS || e.kind==null || len<1 || len>MAX_BYTES || in.available()!=len)
                return null;
            e.payload=new byte[len];in.readFully(e.payload);
            return e;
        } catch(IOException invalid) { return null; }
    }
    private byte[] tag(byte[] payload) {
        try {
            Mac mac=Mac.getInstance("HmacSHA256");
            mac.init(key);return mac.doFinal(payload);
        } catch(GeneralSecurityException impossible) {
            throw new IllegalStateException("HMAC unavailable",impossible);
        }
    }
}
