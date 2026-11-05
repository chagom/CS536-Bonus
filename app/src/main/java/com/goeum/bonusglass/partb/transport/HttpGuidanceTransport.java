package com.goeum.bonusglass.partb.transport;

import com.goeum.bonusglass.partb.model.GuidanceDecision;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/** Sends compact guidance to POST /guidance on the glasses. */
public final class HttpGuidanceTransport implements GuidanceTransport {
    public static final int GUIDANCE_PORT = 8082;
    private final URL guidanceUrl;
    public HttpGuidanceTransport(URL streamUrl) throws Exception {
        guidanceUrl=new URL(streamUrl.getProtocol(),streamUrl.getHost(),GUIDANCE_PORT,"/guidance");
    }
    @Override public void send(GuidanceDecision d) {
        HttpURLConnection c=null;
        try {
            String target=d.normalizedTarget==null?"":d.normalizedTarget[0]+","+d.normalizedTarget[1]+","+
                    d.normalizedTarget[2]+","+d.normalizedTarget[3];
            String body="frameId="+d.frameId+"&timestampNs="+d.sourceTimestampNs+"&level="+d.level+
                    "&target="+URLEncoder.encode(target,"UTF-8")+"&message="+URLEncoder.encode(d.message,"UTF-8");
            c=(HttpURLConnection)guidanceUrl.openConnection(); c.setRequestMethod("POST");
            c.setConnectTimeout(1200); c.setReadTimeout(1200); c.setDoOutput(true);
            c.setRequestProperty("Content-Type","application/x-www-form-urlencoded");
            byte[] bytes=body.getBytes("UTF-8"); c.setFixedLengthStreamingMode(bytes.length);
            try(OutputStream out=c.getOutputStream()){out.write(bytes);} c.getResponseCode();
        } catch(Exception ignored) { } finally { if(c!=null)c.disconnect(); }
    }
}
