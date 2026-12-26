import { createServer as httpServer } from "node:http";
import { createServer as httpsServer } from "node:https";
import { createHash, timingSafeEqual } from "node:crypto";
import { readFileSync } from "node:fs";
import { pathToFileURL } from "node:url";
import { WebSocketServer, WebSocket } from "ws";

const digest = (token) => createHash("sha256").update(token || "", "utf8").digest();
const VALID_ROOM = /^[a-zA-Z0-9_-]{1,64}$/;
const VALID_ID = /^[a-zA-Z0-9_-]{1,80}$/;
const VALID_TOKEN = /^[A-Za-z0-9_-]{43,128}$/;
const channelValid = (value) => Number.isInteger(value) && value >= 1 && value <= 16;
const clean = (value, max) => typeof value === "string" ? value.replace(/[\x00-\x1f\x7f]/g, "").trim().slice(0, max) : "";

function javaHash(str) {
  let h = 0;
  for (let i = 0; i < str.length; i++) h = (Math.imul(31, h) + str.charCodeAt(i)) | 0;
  return h;
}
function bucket(cap, perSec) {
  let credits = cap, last = Date.now();
  return () => {
    const now = Date.now();
    credits = Math.min(cap, credits + (now - last) * perSec / 1000);
    last = now;
    if (credits < 1) return false;
    credits -= 1;
    return true;
  };
}

export function createRelay({ rooms, tls, maxClients = 128, maxRoomMembers = 24, floorMaxMs = 60000, floorIdleMs = 3500 } = {}) {
  if (!Array.isArray(rooms) || rooms.length === 0 || rooms.length > 128) throw new Error("Configure 1–128 private rooms");
  const state = new Map();
  for (const r of rooms) {
    if (!VALID_ROOM.test(r.id || "") || !VALID_TOKEN.test(r.token || "") || state.has(r.id)) {
      throw new Error("Room IDs must be unique and tokens must be random base64url (32 bytes minimum).");
    }
    if(r.codec!==undefined && !["adpcm","opus"].includes(r.codec))throw new Error("Room codec must be adpcm or opus");
    state.set(r.id, { codec:r.codec||"adpcm",id:r.id, name:clean(r.name,64) || r.id, proof:digest(r.token), peers:new Map(), floors:new Map() });
  }

  const respond = (req,res) => {
    if (req.method === "GET" && req.url === "/health") {
      res.writeHead(200, { "Content-Type":"application/json", "Cache-Control":"no-store" }); res.end('{"ok":true}');
    } else {res.writeHead(404);res.end();}
  };
  const server = tls ? httpsServer({...tls, minVersion:"TLSv1.2"}, respond) : httpServer(respond);
  server.requestTimeout = 10000;
  server.headersTimeout = 5000;
  server.maxHeadersCount = 48;
  const wss = new WebSocketServer({noServer:true,maxPayload:4096,perMessageDeflate:false,clientTracking:true});
  const allowedUpgrade = bucket(maxClients * 2, 24);
  const send = (ws,msg) => {
    if(ws.readyState===WebSocket.OPEN && ws.bufferedAmount < 65536) ws.send(JSON.stringify(msg));
  };
  function broadcast(room, msg, predicate=()=>true) {
    for(const p of room.peers.values()) if(predicate(p)) send(p.ws,msg);
  }
  function floorState(room,ch) {
    const floor = room.floors.get(ch);
    broadcast(room,{type:"FLOOR_STATE",channel:ch,speakerId:floor?.peer.id||"",callSign:floor?.peer.callSign||""},p=>p.channel===ch);
  }
  function roster(room) {
    const members = [...room.peers.values()].map(p=>({id:p.id,callSign:p.callSign,channel:p.channel,isHost:false,isTalking:room.floors.get(p.channel)?.peer===p}));
    broadcast(room,{type:"ROSTER",members});
  }
  function release(room,p,ch) {
    if(room.floors.get(ch)?.peer!==p) return;
    room.floors.delete(ch); floorState(room,ch); roster(room);
  }
  function reject(socket,status="401 Unauthorized") {
    socket.end("HTTP/1.1 "+status+"\r\nConnection: close\r\nContent-Length: 0\r\n\r\n");
  }
  server.on("upgrade",(req,socket,head)=>{
    if(req.url!=="/radio" || req.method!=="GET") return reject(socket,"404 Not Found");
    if(!allowedUpgrade() || wss.clients.size >= maxClients) return reject(socket,"503 Service Unavailable");
    const room=state.get(req.headers["x-tron-room"]);
    const auth=typeof req.headers.authorization==="string" && req.headers.authorization.startsWith("Bearer ") ? req.headers.authorization.slice(7):"";
    const authProof=digest(auth.slice(0,128));
    if(!room || !VALID_TOKEN.test(auth) || !timingSafeEqual(authProof,room.proof)) return reject(socket);
    if(room.peers.size>=maxRoomMembers) return reject(socket,"503 Service Unavailable");
    wss.handleUpgrade(req,socket,head,ws=>wss.emit("connection",ws,room));
  });
  wss.on("connection",(ws,room)=>{
    let peer=null, alive=true;
    const allowControl=bucket(20,10), allowAudio=bucket(100,75);
    const joinTimer=setTimeout(()=>ws.close(1008,"Join timeout"),5000);
    const heartbeat=setInterval(()=>{if(!alive){ws.terminate();return;}alive=false;ws.ping();},10000);
    ws.on("pong",()=>{alive=true;});
    ws.on("error",()=>ws.terminate());
    ws.on("message",(raw,isBinary)=>{
      if(isBinary) {
        if(!peer || !allowAudio()) return;
        const bytes=Buffer.from(raw);
        if(bytes.length<41 || bytes.length>2048 || bytes.readUInt16BE(0)!==0x5454 || bytes[2]!==1) return;
        const ch=bytes[3], seq=bytes.readInt32BE(4), sender=bytes.readInt32BE(8), floor=room.floors.get(ch);
        if(!channelValid(ch)||ch!==peer.channel||floor?.peer!==peer||sender!==javaHash(peer.id)||seq<=peer.lastAudioSeq)return;
        peer.lastAudioSeq=seq;floor.last=Date.now();
        for(const p of room.peers.values()) if(p!==peer&&p.channel===ch&&p.ws.readyState===WebSocket.OPEN&&p.ws.bufferedAmount<65536) p.ws.send(bytes,{binary:true});
        return;
      }
      if(!allowControl()){ws.close(1008,"Rate limit");return;}
      let m;try{m=JSON.parse(raw.toString("utf8"));}catch{return ws.close(1007,"Invalid JSON");}
      if(!m||typeof m!=="object"||Array.isArray(m))return ws.close(1007,"Invalid control");
      if(!peer){
        if(m.type!=="JOIN"||!VALID_ID.test(m.peerId||"")||!channelValid(m.channel)||room.peers.has(m.peerId)||room.peers.size>=maxRoomMembers||(m.codec||"adpcm")!==room.codec) return ws.close(1008,"Join rejected or codec mismatch");
        clearTimeout(joinTimer);
        peer={ws,id:m.peerId,callSign:clean(m.callSign,24)||"UNIT",channel:m.channel,lastAudioSeq:-1,lastChat:0};
        room.peers.set(peer.id,peer);send(ws,{type:"JOIN_OK",roomName:room.name,codec:room.codec});roster(room);floorState(room,peer.channel);return;
      }
      if(m.type==="PING"){send(ws,{type:"PONG",ts:Number.isSafeInteger(m.ts)?m.ts:0});return;}
      if(m.type==="UPDATE_PROFILE"){
        if(!channelValid(m.channel))return;
        release(room,peer,peer.channel);peer.channel=m.channel;peer.callSign=clean(m.callSign,24)||peer.callSign;
        roster(room);floorState(room,peer.channel);return;
      }
      const ch=m.channel;
      if(!channelValid(ch)||ch!==peer.channel)return;
      switch(m.type){
      case "PTT_REQUEST":{
        const f=room.floors.get(ch);
        if(f&&f.peer!==peer){send(ws,{type:"PTT_BUSY",channel:ch,callSign:f.peer.callSign});return;}
        if(!f){const now=Date.now();room.floors.set(ch,{peer,start:now,last:now});floorState(room,ch);roster(room);}
        send(ws,{type:"PTT_GRANT",channel:ch});break;
      }
      case "PTT_RELEASE":release(room,peer,ch);break;
      case "CALL_ALERT":
        if(Date.now()-peer.lastChat>=500){peer.lastChat=Date.now();broadcast(room,{type:"CALL_ALERT",channel:ch,callSign:peer.callSign},p=>p!==peer&&p.channel===ch);}break;
      case "LOCATION_UPDATE":{
        // Opaque, fixed-size AES-GCM location packet. Room/channel and sender come from authenticated connection.
        if(typeof m.ciphertext!=="string"||!/^[0-9a-f]{88}$/.test(m.ciphertext))return;
        broadcast(room,{type:"LOCATION_UPDATE",channel:ch,senderId:peer.id,callSign:peer.callSign,ciphertext:m.ciphertext},p=>p!==peer&&p.channel===ch);break;
      }
      case "CHAT_MSG":{
        const now=Date.now(),text=clean(m.text,256),id=clean(m.id,80);
        if(!text||!id||now-peer.lastChat<500)return;peer.lastChat=now;
        broadcast(room,{type:"CHAT_MSG",channel:ch,senderId:peer.id,callSign:peer.callSign,id,text,ts:now},p=>p.channel===ch);break;
      }
      default: break;
      }
    });
    ws.on("close",()=>{clearTimeout(joinTimer);clearInterval(heartbeat);if(peer&&room.peers.get(peer.id)===peer){room.peers.delete(peer.id);release(room,peer,peer.channel);roster(room);}});
  });
  const monitor=setInterval(()=>{const now=Date.now();for(const room of state.values())for(const[ch,f]of room.floors)if(now-f.start>=floorMaxMs||now-f.last>=floorIdleMs)release(room,f.peer,ch);},250);
  return {
    listen(port=8080,host="127.0.0.1"){
      if(!tls && !["127.0.0.1","::1","localhost"].includes(host)) throw new Error("Cleartext relay may only bind to loopback; configure TLS or secure reverse proxy.");
      return new Promise((resolve,reject)=>{server.once("error",reject);server.listen(port,host,()=>{server.removeListener("error",reject);resolve(server.address());});});
    },
    close(){clearInterval(monitor);for(const ws of wss.clients)ws.terminate();return new Promise(resolve=>wss.close(()=>server.close(()=>resolve())));}
  };
}

if(import.meta.url===pathToFileURL(process.argv[1]||"").href){
  const rooms=JSON.parse(process.env.TRON_RELAY_ROOMS||"[]");
  const tls=process.env.TRON_RELAY_TLS_KEY&&process.env.TRON_RELAY_TLS_CERT ? {key:readFileSync(process.env.TRON_RELAY_TLS_KEY),cert:readFileSync(process.env.TRON_RELAY_TLS_CERT)} : undefined;
  const relay=createRelay({rooms,tls});
  const addr=await relay.listen(Number(process.env.PORT||8080),process.env.HOST||"127.0.0.1");
  console.log("TRON TALK relay listening on "+addr.address+":"+addr.port+" ("+(tls?"TLS":"loopback; reverse proxy TLS required")+")");
  for(const signal of ["SIGINT","SIGTERM"])process.on(signal,()=>relay.close().then(()=>process.exit(0)));
}
