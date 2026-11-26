package com.goeum.bonusglass.partb.dashboard;

import android.util.Log;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.DataOutputStream;
import java.io.InputStreamReader;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Collections;
import java.util.ArrayDeque;

import org.json.JSONObject;

/**
 * Read-only local dashboard for demos and research observation.
 */
public final class ResearchDashboardServer implements Closeable {
    public static final int PORT = 8090;
    private static final String TAG = "ResearchDashboard";
    private final ServerSocket server;
    private volatile boolean running = true;
    private volatile String stateJson = "{\"status\":\"waiting\"}";
    private final ArrayDeque<String> metricRows = new ArrayDeque<>();
    private static final int MAX_METRIC_ROWS = 36_000;

    public ResearchDashboardServer() throws Exception {
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(PORT));
    }

    public void start() {
        new Thread(() -> {
            while (running) {
                try {
                    Socket socket = server.accept();
                    new Thread(() -> serve(socket), "dashboard-client").start();
                } catch (Exception error) {
                    if (running) Log.w(TAG, "Dashboard accept failed", error);
                }
            }
        }, "dashboard-server").start();
        Log.i(TAG, "Dashboard listening at " + address());
    }

    public synchronized void update(String json) {
        if (json == null || json.trim().isEmpty()) return;
        stateJson = json;
        try {
            JSONObject d = new JSONObject(json);
            metricRows.addLast(System.currentTimeMillis() + "," + csv(d.optString("circuit")) + ","
                    + d.optBoolean("cvEnabled", true) + "," + d.optDouble("receivedFps") + "," + d.optDouble("payloadMbps") + ","
                    + d.optDouble("arrivalJitterMs") + "," + d.optLong("stalls") + ","
                    + d.optLong("stallDurationMs") + "," + d.optLong("decoderDrops") + "," + d.optLong("senderDrops") + ","
                    + d.optLong("processingMs") + "," + csv(d.optString("trackingState")) + ","
                    + d.optDouble("confidence") + "," + d.optBoolean("gridFitted") + ","
                    + d.optBoolean("autoZoom") + "," + d.optDouble("zoom") + "," + d.optDouble("boardFill") + ","
                    + csv(d.optString("streamSource", "unknown")));
            while (metricRows.size() > MAX_METRIC_ROWS) metricRows.removeFirst();
        } catch (Exception error) {
            Log.w(TAG, "Unable to append metric row", error);
        }
    }

    public String address() {
        return "http://" + localIpv4() + ":" + PORT;
    }

    private void serve(Socket socket) {
        try (Socket client = socket) {
            BufferedReader reader = new BufferedReader(new InputStreamReader(client.getInputStream()));
            String request = reader.readLine();
            if (request == null) return;
            String line;
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
            }
            if (request.startsWith("GET /api/state ")) {
                respond(client, "application/json; charset=utf-8", stateJson);
            } else if (request.startsWith("GET /api/metrics.csv ")) {
                respond(client, "text/csv; charset=utf-8", metricsCsv());
            } else if (request.startsWith("GET / ")) {
                respond(client, "text/html; charset=utf-8", html());
            } else {
                respond(client, "text/plain; charset=utf-8", "Not found");
            }
        } catch (Exception error) {
            Log.w(TAG, "Dashboard request failed", error);
        }
    }

    private static void respond(Socket socket, String contentType, String content) throws Exception {
        byte[] body = content.getBytes("UTF-8");
        DataOutputStream output = new DataOutputStream(socket.getOutputStream());
        output.writeBytes("HTTP/1.1 200 OK\r\nContent-Type: " + contentType
                + "\r\nCache-Control: no-store\r\nAccess-Control-Allow-Origin: *\r\nContent-Length: "
                + body.length + "\r\nConnection: close\r\n\r\n");
        output.write(body);
        output.flush();
    }

    private synchronized String metricsCsv() {
        StringBuilder csv = new StringBuilder("unix_time_ms,circuit,cv_enabled,received_fps,application_mbps,arrival_jitter_ms,stalls,stall_duration_ms,decoder_drops,sender_drops,cv_processing_ms,tracking_state,tracking_confidence,grid_fitted,auto_zoom,zoom,board_fill,stream_source\n");
        for (String row : metricRows) csv.append(row).append('\n');
        return csv.toString();
    }

    private static String csv(String value) {
        return "\"" + (value == null ? "" : value.replace("\"", "\"\"")) + "\"";
    }

    private static String html() {
        return "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width'>"
                + "<title>BonusGlass Live</title><style>"
                + ":root{--bg:#eef2f8;--panel:#ffffff;--inset:#f5f7fb;--line:#e2e8f0;--text:#0f172a;--muted:#64748b;--ok:#059669;--bad:#dc2626;--seen:#7c3aed;--wait:#d97706;--accent:#0284c7}"
                + "*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--text);font:15px/1.45 -apple-system,BlinkMacSystemFont,Inter,Segoe UI,system-ui,sans-serif;font-variant-numeric:tabular-nums}"
                + "main{height:100vh;display:flex;flex-direction:column;gap:12px;padding:14px 20px}"
                + "header{display:flex;align-items:center;gap:14px;flex-wrap:wrap}"
                + "h1{font-size:20px;font-weight:700;margin:0;letter-spacing:-.01em}.circuit{color:var(--muted)}"
                + ".pill{font-size:12px;font-weight:600;letter-spacing:.04em;padding:4px 10px;border-radius:99px;background:#fef3c7;color:var(--wait)}.pill.on{color:var(--ok);background:#d1fae5}"
                + ".meta{color:var(--muted);font-size:13px}.spacer{flex:1}a{color:var(--accent);text-decoration:none;font-size:13px}"
                + ".top{flex:1;min-height:0;display:grid;grid-template-columns:2fr 1fr;gap:12px}"
                + ".card{background:var(--panel);border:1px solid var(--line);border-radius:14px;padding:14px 18px;box-shadow:0 1px 3px rgba(15,23,42,.06),0 4px 14px rgba(15,23,42,.04);display:flex;flex-direction:column;min-height:0}"
                + ".head{display:flex;align-items:baseline;justify-content:space-between;margin-bottom:10px}.title{font-size:13px;font-weight:600;color:var(--muted);text-transform:uppercase;letter-spacing:.08em}"
                + ".tag{font-size:12px;color:var(--muted)}"
                + ".stats{display:grid;grid-template-columns:repeat(7,1fr);border:1px solid var(--line);border-radius:10px;margin-bottom:12px}"
                + ".stat{padding:10px 12px;border-left:1px solid var(--line)}.stat:first-child{border-left:0}"
                + ".lab{font-size:11px;color:var(--muted);text-transform:uppercase;letter-spacing:.06em;white-space:nowrap}.val{font-size:24px;font-weight:600;margin-top:2px}.val small{font-size:12px;color:var(--muted);font-weight:500;margin-left:3px}"
                + "@media(max-width:700px){.stats{grid-template-columns:repeat(4,1fr)}.stat:nth-child(5){border-left:0}}"
                + "#spark{flex:1;min-height:0;display:flex;flex-direction:column;gap:8px}.row{flex:1;min-height:0;display:grid;grid-template-columns:110px 1fr;gap:12px}.row>div:first-child{align-self:center}.row .now{font-size:20px;font-weight:600}"
                + ".spark{width:100%;height:100%;min-height:36px;display:block;background:var(--inset);border-radius:8px}"
                + ".axis{display:flex;justify-content:space-between;margin:6px 0 0 122px;font-size:11px;color:var(--muted)}"
                + ".bar{height:6px;background:var(--line);border-radius:9px;overflow:hidden;margin-bottom:14px}.fill{height:100%;background:var(--ok);transition:width .4s}"
                + ".graphBox{flex:1;min-height:80px}.graph{width:100%;height:100%;display:block}"
                + ".comp{fill:var(--inset);stroke:var(--line);stroke-width:1.5}.compLabel{fill:var(--text);font-size:15px;font-weight:600}.term{stroke:var(--panel);stroke-width:3}.termLabel{fill:var(--muted);font-size:12px}"
                + ".legend{display:flex;flex-wrap:wrap;gap:6px 14px;margin-top:8px;font-size:12px;color:var(--muted)}.legend i,.net i{display:inline-block;width:8px;height:8px;border-radius:50%;margin-right:6px;vertical-align:1px}"
                + ".nets{display:grid;gap:4px}.net{display:flex;align-items:center;padding:5px 10px;border-radius:7px;background:var(--inset);font-size:13px}.net span{margin-left:auto;padding-left:10px;color:var(--muted);font-size:12px;text-align:right}"
                + ".talk{flex:none;height:clamp(150px,24vh,240px);display:grid;grid-template-columns:1fr 1fr;gap:12px}.talk .card{display:flex;flex-direction:column;gap:10px;padding:16px 22px;border-left:4px solid var(--accent)}.talk .card.gl{border-left-color:var(--ok)}.say{flex:1;min-height:0;font-size:clamp(18px,2.4vw,30px);line-height:1.3;font-weight:500;color:var(--text);overflow:hidden;display:-webkit-box;-webkit-line-clamp:4;-webkit-box-orient:vertical}#glasses{color:#047857}"
                + "@media(max-width:900px){main{height:auto}.talk{grid-template-columns:1fr}.say{font-size:20px}.top{grid-template-columns:1fr}.row{height:90px;flex:none}.graphBox{height:420px;flex:none}}"
                + "</style></head><body><main>"
                + "<header><h1>BonusGlass Live</h1><span class='circuit' id='circuit'>Connecting…</span><span class='pill' id='tracking'>WAITING</span><span class='meta' id='vision'></span><span class='spacer'></span><a href='/api/metrics.csv' download>Download metrics CSV</a></header>"
                + "<div class='top'><section class='card'><div class='head'><span class='title'>Stream</span><span class='tag' id='mode'>CV ON</span></div>"
                + "<div class='stats'><div class='stat'><div class='lab'>Frame rate</div><div class='val'><span id='fps'>0</span><small>fps</small></div></div><div class='stat'><div class='lab'>Throughput</div><div class='val'><span id='throughput'>0</span><small>Mbps</small></div></div>"
                + "<div class='stat'><div class='lab'>Jitter</div><div class='val'><span id='jitter'>0</span><small>ms</small></div></div><div class='stat'><div class='lab'>Stalls</div><div class='val' id='stalls'>0</div></div>"
                + "<div class='stat'><div class='lab'>Decoder drops</div><div class='val' id='ddrops'>0</div></div><div class='stat'><div class='lab' id='sdropsLab'>Sender drops</div><div class='val' id='sdrops'>0</div></div>"
                + "<div class='stat'><div class='lab'>CV time</div><div class='val'><span id='latency'>0</span><small>ms</small></div></div></div>"
                + "<div id='spark'></div><div class='axis'><span>−90 s</span><span>now</span></div></section>"
                + "<section class='card'><div class='head'><span class='title'>Circuit</span><span class='tag'><span id='coverage'>0</span>% connected</span></div><div class='bar'><div class='fill' id='fill'></div></div>"
                + "<div class='graphBox'><svg class='graph' id='graph' viewBox='0 0 460 100' preserveAspectRatio='xMidYMin meet'></svg></div>"
                + "<div class='legend'><span><i style='background:var(--ok)'></i>done</span><span><i style='background:var(--seen)'></i>seen by AI</span><span><i style='background:var(--bad)'></i>looks wrong</span><span><i style='background:var(--wait)'></i>not yet</span></div>"
                + "<div class='head' style='margin:12px 0 6px'><span class='title'>Connections</span></div><div class='nets' id='nets'></div></section></div>"
                + "<div class='talk'><section class='card'><span class='title'>Assistant says</span><div class='say' id='agent'>Waiting for session state.</div></section><section class='card gl'><span class='title'>On the glasses</span><div class='say' id='glasses'>—</div></section></div></main><script>"
                + "const $=id=>document.getElementById(id);const esc=s=>String(s).replace(/[&<>]/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;'}[c]));"
                + "const tone=s=>s==='CORRECT'?'var(--ok)':s==='INCORRECT'?'var(--bad)':s==='SEEN'?'var(--seen)':'var(--wait)';"
                + "function graph(d){const svg=$('graph'),nodes=d.nodes||[],edges=d.edges||[],groups=[...new Set(nodes.map(n=>n.componentId))],pos={},W=460,BW=330,ROW=24;let y=4,out='',dots='';"
                + "groups.forEach(g=>{const m=nodes.filter(n=>n.componentId===g),h=36+m.length*ROW;out+=`<rect class='comp' x='4' y='${y}' width='${BW}' height='${h}' rx='10'/><text class='compLabel' x='18' y='${y+24}'>${esc(m[0]?.component||g)}</text>`;"
                + "m.forEach((n,j)=>{const cy=y+46+j*ROW;pos[n.id]={x:4+BW,y:cy};out+=`<text class='termLabel' x='${BW-14}' y='${cy+4}' text-anchor='end'>${esc(n.label)}</text>`});y+=h+12});"
                + "edges.map(e=>({e,a:pos[e.source],b:pos[e.target]})).filter(o=>o.a&&o.b).sort((p,q)=>Math.abs(p.a.y-p.b.y)-Math.abs(q.a.y-q.b.y)).forEach(({e,a,b},i)=>{const c=tone(e.state),x=a.x+18+i*15;"
                + "out+=`<path d='M ${a.x} ${a.y} H ${x-8} Q ${x} ${a.y} ${x} ${a.y+(b.y>a.y?8:-8)} V ${b.y+(b.y>a.y?-8:8)} Q ${x} ${b.y} ${x-8} ${b.y} H ${b.x}' fill='none' stroke='${c}' stroke-width='2.5' ${e.state==='UNKNOWN'?\"stroke-dasharray='5 5'\":''}><title>${esc(e.label)}</title></path>`;"
                + "dots+=`<circle class='term' cx='${a.x}' cy='${a.y}' r='5.5' fill='${c}'/><circle class='term' cx='${b.x}' cy='${b.y}' r='5.5' fill='${c}'/>`});"
                + "if(d.wireDetected){out+=`<line x1='20' y1='${y+10}' x2='${BW-20}' y2='${y+10}' stroke='#db2777' stroke-width='3' stroke-linecap='round'/><text class='termLabel' x='20' y='${y+32}'>Observed wire ${esc(d.endpointA)} – ${esc(d.endpointB)}</text>`;y+=44}"
                + "svg.setAttribute('viewBox',`0 0 ${W} ${Math.max(60,y)}`);svg.innerHTML=out+dots}"
                + "const hist=[],series=[[d=>d.receivedFps||d.fps,'Frame rate','fps','#0284c7'],[d=>d.payloadMbps,'Throughput','Mbps','#7c3aed'],[d=>d.arrivalJitterMs,'Jitter','ms','#d97706']];"
                + "function spark(d){hist.push(d);if(hist.length>90)hist.shift();$('spark').innerHTML=series.map(([get,name,unit,color])=>{const v=hist.map(h=>Number(get(h)||0)),top=Math.max(1,...v)*1.15,x=i=>(i+90-v.length)*600/89,y=n=>70-n/top*64,"
                + "line=v.map((n,i)=>`${x(i).toFixed(1)},${y(n).toFixed(1)}`).join(' ');return `<div class='row'><div><div class='lab'>${name}</div><div class='now'>${v[v.length-1].toFixed(1)}<small style='font-size:12px;color:var(--muted);margin-left:3px'>${unit}</small></div></div>"
                + "<svg class='spark' viewBox='0 0 600 72' preserveAspectRatio='none'><line x1='0' x2='600' y1='${y(top/1.15).toFixed(1)}' y2='${y(top/1.15).toFixed(1)}' stroke='#cbd5e1' stroke-dasharray='3 4' vector-effect='non-scaling-stroke'/><polygon points='${x(0).toFixed(1)},72 ${line} 600,72' fill='${color}' fill-opacity='.12'/><polyline points='${line}' fill='none' stroke='${color}' stroke-width='2' stroke-linejoin='round' vector-effect='non-scaling-stroke'/></svg></div>`}).join('')}"
                + "async function tick(){try{const d=await fetch('/api/state',{cache:'no-store'}).then(r=>r.json());spark(d);"
                + "$('circuit').textContent=d.circuit||'No circuit';$('tracking').textContent=d.trackingState||'WAITING';$('tracking').className='pill'+(d.trackingState==='TRACKING'?' on':'');"
                + "$('vision').textContent=`confidence ${Number(d.confidence||0).toFixed(2)} · ${d.holes||0} holes`;$('mode').textContent=d.cvEnabled===false?'CV OFF':'CV ON';"
                + "$('fps').textContent=Number(d.receivedFps||d.fps||0).toFixed(1);$('throughput').textContent=Number(d.payloadMbps||0).toFixed(2);$('jitter').textContent=Number(d.arrivalJitterMs||0).toFixed(1);"
                + "$('stalls').innerHTML=`${d.stalls||0}<small>${(Number(d.stallDurationMs||0)/1000).toFixed(1)} s</small>`;$('ddrops').textContent=d.decoderDrops||0;$('sdrops').textContent=d.senderDrops||0;$('sdropsLab').textContent=d.streamSource==='replay'?'Replay server drops':'Sender drops';$('latency').textContent=d.processingMs||0;"
                + "$('coverage').textContent=Math.round((d.coverage||0)*100);$('fill').style.width=`${(d.coverage||0)*100}%`;"
                + "$('nets').innerHTML=(d.nets||[]).map(n=>`<div class='net'><i style='background:${tone(n.state)}'></i>${esc(n.label)}<span>${esc(n.detail||n.state)}</span></div>`).join('');graph(d);$('agent').textContent=d.assistant||'—';$('glasses').textContent=d.glasses||'—';}catch(e){}setTimeout(tick,1000)}tick();"
                + "</script></body></html>";
    }

    /** Wi-Fi first, then the hotspot; never the mobile data link, which a laptop cannot reach. */
    private static String localIpv4() {
        try {
            java.util.List<NetworkInterface> networks =
                    Collections.list(NetworkInterface.getNetworkInterfaces());
            for (String prefix : new String[]{"wlan", "swlan", "ap", ""}) {
                for (NetworkInterface network : networks) {
                    String name = network.getName();
                    if (!name.startsWith(prefix) || name.startsWith("rmnet") || name.startsWith("ccmni")
                            || name.startsWith("dummy") || name.startsWith("tun")) continue;
                    String address = ipv4Of(network);
                    if (address != null) return address;
                }
            }
        } catch (Exception ignored) {
        }
        return "127.0.0.1";
    }

    private static String ipv4Of(NetworkInterface network) throws Exception {
        if (!network.isUp() || network.isLoopback()) return null;
        for (java.net.InetAddress address : Collections.list(network.getInetAddresses())) {
            if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                return address.getHostAddress();
            }
        }
        return null;
    }

    @Override
    public void close() {
        running = false;
        try {
            server.close();
        } catch (Exception ignored) {
        }
    }
}
