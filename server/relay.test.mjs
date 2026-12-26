import { test } from "node:test";
import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import { once } from "node:events";
import { WebSocket } from "ws";
import { createRelay } from "./relay.mjs";

const token=randomBytes(32).toString("base64url"), other=randomBytes(32).toString("base64url");
const fresh=async()=>{
  const relay=createRelay({rooms:[{id:"r1",token,name:"One"},{id:"r2",token:other,name:"Two",codec:"opus"}],floorIdleMs:700});
  const addr=await relay.listen(0);return {relay,url:"ws://127.0.0.1:"+addr.port+"/radio"};
};
function wait(ms){return new Promise(r=>setTimeout(r,ms));}
function client(url,id,channel=1,room="r1",secret=token,codec="adpcm"){
  const ws=new WebSocket(url,{headers:{"Authorization":"Bearer "+secret,"X-Tron-Room":room}});
  const frames=[], waiting=[];
  ws.on("message",(raw,isBinary)=>{frames.push(isBinary?Buffer.from(raw):JSON.parse(raw.toString()));for(const f of waiting.splice(0))f();});
  ws.on("error",()=>{});
  const next=async(predicate,timeout=1500)=>{
    const end=Date.now()+timeout;
    while(Date.now()<end){
      const i=frames.findIndex(predicate);if(i!==-1)return frames.splice(i,1)[0];
      await Promise.race([new Promise(resolve=>waiting.push(resolve)),wait(30)]);
    }
    throw new Error("Expected frame not found");
  };
  const send=(type,data={})=>ws.send(JSON.stringify({type,...data}));
  const join=async()=>{await once(ws,"open");send("JOIN",{peerId:id,callSign:id,channel,codec});return next(m=>m.type==="JOIN_OK");};
  return {ws,frames,next,send,join};
}
function packet(id,channel,seq){
  const b=Buffer.alloc(80,9);b.writeUInt16BE(0x5454);b[2]=1;b[3]=channel;b.writeInt32BE(seq,4);
  let h=0;for(const c of id)h=(Math.imul(h,31)+c.charCodeAt(0))|0;b.writeInt32BE(h,8);return b;
}
test("rejects invalid invite; cleartext cannot bind publicly",async()=>{
  const {relay,url}=await fresh();
  try{
    const bad=client(url,"bad",1,"r1",other);
    const [err]=await once(bad.ws,"error");assert.match(err.message,/401/);
  }finally{await relay.close();}
  const another=createRelay({rooms:[{id:"r",token}]});
  assert.throws(()=>another.listen(0,"0.0.0.0"), /loopback/);
  await another.close();
});
test("authenticated half-duplex floor, channel/room isolation, release and replay checks",async()=>{
  const {relay,url}=await fresh();
  try{
    const a=client(url,"alpha"),b=client(url,"bravo"),c=client(url,"charlie",2),
      d=client(url,"delta",1,"r2",other,"opus");
    await Promise.all([a.join(),b.join(),c.join(),d.join()]);
    await wait(50);for(const x of [a,b,c,d])x.frames.length=0;
    a.send("PTT_REQUEST",{channel:1});await a.next(m=>m.type==="PTT_GRANT");
    b.send("PTT_REQUEST",{channel:1});await b.next(m=>m.type==="PTT_BUSY"&&m.callSign==="alpha");
    const good=packet("alpha",1,1);a.ws.send(good);assert.deepEqual(await b.next(Buffer.isBuffer),good);
    a.ws.send(good);a.ws.send(packet("bravo",1,2));b.ws.send(packet("bravo",1,1));await wait(150);
    assert.equal(b.frames.filter(Buffer.isBuffer).length,0);assert.equal(c.frames.filter(Buffer.isBuffer).length,0);assert.equal(d.frames.filter(Buffer.isBuffer).length,0);
    a.send("PTT_RELEASE",{channel:1});await Promise.all([a.next(m=>m.type==="FLOOR_STATE"&&!m.speakerId),b.next(m=>m.type==="FLOOR_STATE"&&!m.speakerId)]);
    b.send("PTT_REQUEST",{channel:1});await b.next(m=>m.type==="PTT_GRANT");
    b.send("CHAT_MSG",{channel:1,id:"msg1",text:"halo"});assert.equal((await a.next(m=>m.type==="CHAT_MSG")).text,"halo");
    await a.next(m=>m.type==="FLOOR_STATE"&&m.speakerId==="bravo");b.ws.close();await a.next(m=>m.type==="FLOOR_STATE"&&!m.speakerId);
    a.send("PTT_REQUEST",{channel:1});await a.next(m=>m.type==="PTT_GRANT");
    await a.next(m=>m.type==="FLOOR_STATE"&&!m.speakerId,2500);
  }finally{await relay.close();}
});
test("room codec pinned: mismatched join rejected",async()=>{
  const {relay,url}=await fresh();
  try{
    const a=client(url,"alpha",1,"r2",other,"adpcm");
    await once(a.ws,"open");a.send("JOIN",{peerId:"alpha",callSign:"A",channel:1,codec:"adpcm"});
    const [code,reason]=await once(a.ws,"close");assert.equal(code,1008);assert.match(reason.toString(),/codec/i);
  }finally{await relay.close();}
});

test("location ciphertext is forwarded only in sender's active channel and room",async()=>{
  const {relay,url}=await fresh();
  try {
    const a=client(url,"alpha"),b=client(url,"bravo"),c=client(url,"charlie",2),d=client(url,"delta",1,"r2",other,"opus");
    await Promise.all([a.join(),b.join(),c.join(),d.join()]);
    await wait(50);for(const x of [a,b,c,d])x.frames.length=0;
    a.send("LOCATION_UPDATE",{channel:1,ciphertext:"bad",latitude:1.5});
    a.send("LOCATION_UPDATE",{channel:2,ciphertext:"ab".repeat(44)});
    a.send("LOCATION_UPDATE",{channel:1,ciphertext:"cd".repeat(44),senderId:"impostor",latitude:1.5});
    const received=await b.next(m=>m.type==="LOCATION_UPDATE");
    assert.equal(received.senderId,"alpha");assert.equal(received.channel,1);
    assert.equal(received.ciphertext,"cd".repeat(44));assert.equal(received.latitude,undefined);
    await wait(150);assert.equal(b.frames.filter(m=>m.type==="LOCATION_UPDATE").length,0);
    for(const x of [a,c,d])assert.equal(x.frames.filter(m=>m.type==="LOCATION_UPDATE").length,0);
  } finally {await relay.close();}
});
