package com.killer560.hub.util;

import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A home router's port service (UPnP IGD: SSDP and SOAP). Blocking: never on the render thread. The description and the control address must
 * lie on the very address that answered the search, no redirect or proxy is followed, and sizes and times are capped.
 *
 * @param localIp this PC as the router sees it
 */
public record Igd(String controlUrl, String serviceType, String localIp) {

    private static final int SEARCH_MS = 2500, STEP_MS = 3000, WHOLE_MS = 6000;
    private static final Pattern LOCATION = Pattern.compile("(?im)^location:\\s*(\\S+)\\s*$");

    /** One M-SEARCH for an internet gateway; the first LOCATION on the device that answered, or null. {@code only}: no other device's answer counts. */
    public static String search(InetSocketAddress target, InetAddress only) throws IOException {
        String search = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\n"
                + "ST: urn:schemas-upnp-org:device:InternetGatewayDevice:1\r\n\r\n";
        byte[] out = search.getBytes(StandardCharsets.US_ASCII);
        try (DatagramSocket s = new DatagramSocket()) {
            s.setSoTimeout(500);
            s.send(new DatagramPacket(out, out.length, target));
            long end = System.currentTimeMillis() + SEARCH_MS;
            byte[] buf = new byte[2048];
            while (System.currentTimeMillis() < end) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try {
                    s.receive(p);
                    if (only != null && !only.equals(p.getAddress())) continue;
                    Matcher m = LOCATION.matcher(new String(p.getData(), 0, p.getLength(), StandardCharsets.US_ASCII));
                    if (m.find() && p.getAddress().getHostAddress().equals(URI.create(m.group(1)).getHost())) return m.group(1);
                } catch (SocketTimeoutException | IllegalArgumentException e) {
                    // the next answer
                }
            }
        }
        return null;
    }

    /** The WANIPConnection / WANPPPConnection service of the description at {@code location}, or null. */
    public static Igd describe(String location) throws Exception {
        URL url = URI.create(location).toURL();
        if (!"http".equals(url.getProtocol())) return null;
        HttpResponse<byte[]> page = ask(HttpRequest.newBuilder(url.toURI()), 256 * 1024);
        if (page.statusCode() != 200) return null;
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setNamespaceAware(false);
        NodeList services = f.newDocumentBuilder().parse(new ByteArrayInputStream(page.body())).getElementsByTagName("service");
        for (int i = 0; i < services.getLength(); i++) {
            Element s = (Element) services.item(i);
            String type = text(s, "serviceType");
            String control = text(s, "controlURL");
            if (type == null || control == null) continue;
            if (type.contains(":WANIPConnection:") || type.contains(":WANPPPConnection:")) {
                URI ctl = url.toURI().resolve(control.trim());
                if (!url.getHost().equals(ctl.getHost()) || !"http".equals(ctl.getScheme())) continue;
                return new Igd(ctl.toString(), type.trim(), localFor(InetAddress.getByName(url.getHost())).getHostAddress());
            }
        }
        return null;
    }

    /** One request, whole within {@link #WHOLE_MS} however slowly it drips, and at most {@code most} bytes. */
    private static HttpResponse<byte[]> ask(HttpRequest.Builder request, int most) throws IOException {
        HttpClient c = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).proxy(HttpClient.Builder.NO_PROXY)
                .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofMillis(STEP_MS)).build();
        try {
            return c.sendAsync(request.build(), BodyHandlers.limiting(BodyHandlers.ofByteArray(), most)).get(WHOLE_MS, TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw e.getCause() instanceof IOException io ? io : new IOException(e.getCause());
        } catch (TimeoutException e) {
            throw new SocketTimeoutException("the router took too long");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        } finally {
            c.shutdownNow();
        }
    }

    private static String text(Element parent, String tag) {
        NodeList l = parent.getElementsByTagName(tag);
        return l.getLength() == 0 ? null : l.item(0).getTextContent();
    }

    /** The text of a reply's {@code tag}, or null. */
    public static String tag(String xml, String tag) {
        Matcher m = Pattern.compile("<(?:\\w+:)?" + tag + "(?:\\s[^>]*)?>([^<]*)</").matcher(xml);
        return m.find() ? m.group(1) : null;
    }

    /** {reply body, null} when it was done, else {null, the UPnP error or HTTP status}. Some routers (eero) send their errors with HTTP 200. */
    public String[] soap(String action, String args) throws IOException {
        String envelope = "<?xml version=\"1.0\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\""
                + " s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:" + action + " xmlns:u=\""
                + serviceType + "\">" + args + "</u:" + action + "></s:Body></s:Envelope>";
        HttpResponse<byte[]> r = ask(HttpRequest.newBuilder(URI.create(controlUrl)).header("Content-Type", "text/xml; charset=\"utf-8\"")
                .header("SOAPAction", "\"" + serviceType + "#" + action + "\"").POST(HttpRequest.BodyPublishers.ofString(envelope)), 64 * 1024);
        int status = r.statusCode();
        String body = new String(r.body(), StandardCharsets.UTF_8);
        String code = tag(body, "errorCode");
        if (status == 200 && code == null && !body.matches("(?s).*<(?:\\w+:)?Fault[\\s>].*")) return new String[]{body, null};
        String desc = tag(body, "errorDescription");
        return new String[]{null, (code == null ? "HTTP " + status : "error " + code.trim())
                + (desc == null ? "" : " " + desc.toLowerCase(Locale.ROOT))};
    }

    /** This PC's own address on the way to {@code peer}. Sends nothing. */
    public static InetAddress localFor(InetAddress peer) throws IOException {
        try (DatagramSocket probe = new DatagramSocket()) {
            probe.connect(peer, 9);
            return probe.getLocalAddress();
        }
    }

    /** 100.64.0.0/10, the carrier-grade NAT range: a mapping there never reaches the internet. */
    public static boolean carrierNat(InetAddress a) {
        byte[] b = a.getAddress();
        return b.length == 4 && (b[0] & 0xff) == 100 && (b[1] & 0xc0) == 64;
    }
}
