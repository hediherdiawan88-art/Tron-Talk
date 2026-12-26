package com.example

import com.example.core.crypto.RoomCrypto
import com.example.core.location.*
import org.junit.Assert.*
import org.junit.Test

class MemberLocationWireTest {
    private val key = RoomCrypto.deriveKey("TEST8X9A")
    private val now = 1_800_000_000_000L
    @Test fun quantizesAndAuthenticatesWithoutPlaintext() {
        val p = ApproximatePoint.from(-6.54321, 106.67891)!!
        assertEquals(-6.54, p.latitude, 0.0001); assertEquals(106.68,p.longitude,0.0001)
        val cipher = LocationWire.encrypt(key,"member-a",3,p,now)!!
        assertEquals(88,cipher.length); assertFalse(cipher.contains("-6.54"))
        val result = LocationWire.decrypt(key,"member-a","A",3,cipher,now)!!
        assertEquals(p,result.point)
        assertNull(LocationWire.decrypt(key,"member-a","A",4,cipher,now))
        assertNull(LocationWire.decrypt(key,"member-b","B",3,cipher,now))
        assertNull(LocationWire.decrypt(RoomCrypto.deriveKey("WRONG"),"member-a","A",3,cipher,now))
    }
    @Test fun invalidCoordinatesAndExpiredPacketsRejected() {
        assertNull(ApproximatePoint.from(Double.NaN,1.0))
        assertNull(ApproximatePoint.from(91.0,1.0))
        assertNull(LocationWire.encrypt(key,"a",1,ApproximatePoint(0.0,181.0),now))
        val c=LocationWire.encrypt(key,"a",1,ApproximatePoint(0.0,0.0),now)!!
        assertNull(LocationWire.decrypt(key,"a","A",1,c,now+LocationWire.TTL_MS+1))
    }
    @Test fun clearPacketReplayChannelRosterAndExpiry() {
        val s=MemberLocationStore()
        val update=LocationUpdate("a","UNIT",1,now,ApproximatePoint(0.0,0.0))
        assertTrue(s.accept(update,100,"b",1))
        assertFalse(s.accept(update,200,"b",1))
        assertEquals(1,s.snapshot(200,setOf("a"),"b").size)
        assertFalse(s.accept(update.copy(channel=2,sentAt=now+1),200,"b",1))
        val c=LocationWire.encrypt(key,"a",1,null,now+1)!!
        assertTrue(s.accept(LocationWire.decrypt(key,"a","UNIT",1,c,now+1)!!,300,"b",1))
        assertTrue(s.snapshot(300,setOf("a"),"b").isEmpty())
        assertTrue(s.accept(update.copy(sentAt=now+2),400,"b",1))
        assertTrue(s.snapshot(401,emptySet(),"b").isEmpty())
        assertTrue(s.accept(update.copy(sentAt=now+3),500,"b",1))
        assertTrue(s.snapshot(500+LocationWire.TTL_MS+1,setOf("a"),"b").isEmpty())
        s.clear()
        assertTrue(s.snapshot(100,setOf("a"),"b").isEmpty())
    }
    @Test fun radarHandlesDatelineWithoutLongWayAround() {
        val pos=relativePosition(ApproximatePoint(0.0,179.99),ApproximatePoint(0.0,-179.99))
        assertEquals(2.2264,pos.distanceKm,0.01)
    }
}
