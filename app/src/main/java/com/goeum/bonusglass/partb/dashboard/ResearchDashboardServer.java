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

/** Read-only local dashboard for demos and research observation. */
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
                    + d.optLong("stallDurationMs") + "," + d.optLong("decoderDrops") + ","
                    + d.optLong("processingMs") + "," + csv(d.optString("trackingState")) + ","
                    + d.optDouble("confidence"));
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
            while ((line = reader.readLine()) != null && !line.isEmpty()) { }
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
        StringBuilder csv = new StringBuilder("unix_time_ms,circuit,cv_enabled,received_fps,application_mbps,arrival_jitter_ms,stalls,stall_duration_ms,decoder_drops,cv_processing_ms,tracking_state,tracking_confidence\n");
        for (String row : metricRows) csv.append(row).append('\n');
        return csv.toString();
    }

    private static String csv(String value) {
        return "\"" + (value == null ? "" : value.replace("\"", "\"\"")) + "\"";
    }

    private static String html() {
        return "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width'>"
                + "<title>BonusGlass Live Circuit</title><style>"
                + "body{margin:0;background:#0b1120;color:#e5e7eb;font:16px system-ui}main{max-width:1100px;margin:auto;padding:28px}"
                + "h1{font-size:32px;margin:0}.sub{color:#93c5fd;margin:6px 0 24px}.grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(220px,1fr));gap:14px}"
                + ".card{background:#111c31;border:1px solid #26334d;border-radius:18px;padding:18px}.big{font-size:30px;font-weight:800}.muted{color:#94a3b8}"
                + ".bar{height:12px;background:#26334d;border-radius:9px;overflow:hidden}.fill{height:100%;background:#38bdf8}.nets{display:grid;gap:10px;margin-top:12px}"
                + ".net{padding:13px;border-radius:12px;background:#172033;border-left:6px solid #facc15}.ok{border-color:#34d399}.bad{border-color:#f87171}"
                + ".graphWrap{overflow:hidden;margin-top:12px;background:#0b1324;border-radius:14px}.graph{width:100%;height:350px}"
                + ".component{fill:#17243d;stroke:#3b4d6c;stroke-width:2}.terminal{fill:#facc15;stroke:#0b1120;stroke-width:4}.edge{stroke:#facc15;stroke-width:5;stroke-dasharray:10 8}.edgeLabel{fill:#fde68a;font-size:13px}.componentLabel{fill:#e5e7eb;font-weight:700;font-size:15px}.terminalLabel{fill:#cbd5e1;font-size:12px}.observed{stroke:#f472b6;stroke-width:6}.observedNode{fill:#f472b6}"
                + "code{color:#f0abfc}#agent{color:#a7f3d0}footer{color:#64748b;margin-top:18px}</style></head><body><main>"
                + "<h1>BonusGlass Live Circuit</h1><div class='sub' id='circuit'>Connecting…</div>"
                + "<div class='grid'><section class='card'><div class='muted'>Tracking</div><div class='big' id='tracking'>—</div><div id='vision'></div></section>"
                + "<section class='card'><div class='muted'>Stream · <span id='mode'>CV ON</span></div><div class='big'><span id='fps'>0</span> fps</div><div id='throughput'></div><div id='jitter'></div><div id='stalls'></div><div id='latency'></div><div style='margin-top:10px'><a href='/api/metrics.csv' download style='color:#7dd3fc'>Download metrics CSV</a></div></section>"
                + "<section class='card'><div class='muted'>Coverage</div><div class='big'><span id='coverage'>0</span>%</div><div class='bar'><div class='fill' id='fill'></div></div></section>"
                + "<section class='card'><div class='muted'>Observed wire</div><div class='big' id='wire'>None</div><div id='wireConfidence'></div></section></div>"
                + "<section class='card' style='margin-top:14px'><div class='muted'>Electrical constraints</div><div class='nets' id='nets'></div></section>"
                + "<section class='card' style='margin-top:14px'><div class='muted'>Circuit graph</div><div class='graphWrap'><svg class='graph' id='graph' viewBox='0 0 900 400'></svg></div>"
                + "<div class='muted' style='margin-top:10px'>Dashed yellow = required but unverified · green = correct · red = incorrect · pink = physically observed wire</div></section>"
                + "<section class='card' style='margin-top:14px'><div class='muted'>B·BOT</div><div id='agent'>Waiting for session state.</div></section>"
                + "<footer>Read-only local dashboard · refreshes automatically</footer></main><script>"
                + "const $=id=>document.getElementById(id);const esc=s=>String(s).replace(/[&<>]/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;'}[c]));"
                + "function graph(d){const svg=$('graph'),nodes=d.nodes||[],edges=d.edges||[],groups=[...new Set(nodes.map(n=>n.componentId))],pos={};let out='';"
                + "groups.forEach((g,i)=>{const members=nodes.filter(n=>n.componentId===g),x=70+i*(760/Math.max(1,groups.length-1)),y=70;out+=`<rect class='component' x='${x-55}' y='30' width='110' height='250' rx='18'/><text class='componentLabel' x='${x}' y='58' text-anchor='middle'>${esc(members[0]?.component||g)}</text>`;members.forEach((n,j)=>{const ny=y+65+j*105;pos[n.id]={x,y:ny};out+=`<circle class='terminal' cx='${x}' cy='${ny}' r='13'/><text class='terminalLabel' x='${x}' y='${ny+30}' text-anchor='middle'>${esc(n.label)}</text>`})});"
                + "edges.forEach((e,i)=>{const a=pos[e.source],b=pos[e.target];if(!a||!b)return;const color=e.state==='CORRECT'?'#34d399':e.state==='INCORRECT'?'#f87171':'#facc15',dash=e.state==='UNKNOWN'?'10 8':'none',my=(a.y+b.y)/2-10-i*8;out=`<path d='M ${a.x} ${a.y} C ${(a.x+b.x)/2} ${a.y}, ${(a.x+b.x)/2} ${b.y}, ${b.x} ${b.y}' fill='none' stroke='${color}' stroke-width='5' stroke-dasharray='${dash}'/><text class='edgeLabel' x='${(a.x+b.x)/2}' y='${my}' text-anchor='middle'>${esc(e.label)}</text>`+out});if(d.wireDetected){out+=`<line class='observed' x1='310' y1='345' x2='590' y2='345'/><circle class='observedNode' cx='310' cy='345' r='10'/><circle class='observedNode' cx='590' cy='345' r='10'/><text class='terminalLabel' x='310' y='375' text-anchor='middle'>${esc(d.endpointA)}</text><text class='terminalLabel' x='590' y='375' text-anchor='middle'>${esc(d.endpointB)}</text><text x='450' y='332' fill='#f9a8d4' text-anchor='middle'>Observed physical wire</text>`}svg.innerHTML=out}"
                + "async function tick(){try{const d=await fetch('/api/state',{cache:'no-store'}).then(r=>r.json());"
                + "$('circuit').textContent=d.circuit||'No circuit';$('tracking').textContent=d.trackingState||'WAITING';$('tracking').style.color=d.trackingState==='TRACKING'?'#34d399':'#facc15';"
                + "$('vision').textContent=`confidence ${Number(d.confidence||0).toFixed(2)} · ${d.holes||0} holes`;$('mode').textContent=d.cvEnabled===false?'CV OFF':'CV ON';$('fps').textContent=Number(d.receivedFps||d.fps||0).toFixed(1);$('throughput').textContent=`Application stream ${Number(d.payloadMbps||0).toFixed(2)} Mbps`;$('jitter').textContent=`Arrival jitter ${Number(d.arrivalJitterMs||0).toFixed(1)} ms`;$('stalls').textContent=`Stalls ${d.stalls||0} · ${(Number(d.stallDurationMs||0)/1000).toFixed(2)} s · decoder drops ${d.decoderDrops||0}`;$('latency').textContent=`CV ${d.processingMs||0} ms`;"
                + "$('coverage').textContent=Math.round((d.coverage||0)*100);$('fill').style.width=`${(d.coverage||0)*100}%`;$('wire').textContent=d.wireDetected?`${d.endpointA} ↔ ${d.endpointB}`:'None';"
                + "$('wireConfidence').textContent=d.wireDetected?`confidence ${Number(d.wireConfidence||0).toFixed(2)}`:'No physical wire confirmed';"
                + "$('nets').innerHTML=(d.nets||[]).map(n=>`<div class='net ${n.state==='CORRECT'?'ok':n.state==='INCORRECT'?'bad':''}'><b>${esc(n.label)}</b> · ${esc(n.state)}</div>`).join('');graph(d);$('agent').textContent=d.assistant||'—';}catch(e){}setTimeout(tick,750)}tick();"
                + "</script></body></html>";
    }

    private static String localIpv4() {
        try {
            java.util.List<NetworkInterface> networks =
                    Collections.list(NetworkInterface.getNetworkInterfaces());
            for (NetworkInterface network : networks) {
                if (!network.getName().startsWith("wlan")) continue;
                String address = ipv4Of(network);
                if (address != null) return address;
            }
            for (NetworkInterface network : networks) {
                if (!network.isUp() || network.isLoopback()) continue;
                String address = ipv4Of(network);
                if (address != null) return address;
            }
        } catch (Exception ignored) { }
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

    @Override public void close() {
        running = false;
        try { server.close(); } catch (Exception ignored) { }
    }
}
