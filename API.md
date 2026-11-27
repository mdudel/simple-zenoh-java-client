# API reference: Publisher, Subscriber & Scout options

This page documents every builder option on `PureJavaZenohPublisher`,
`PureJavaZenohSubscriber`, and `PureJavaZenohScout`, plus examples for
TCP, TLS, mTLS, WebSocket, multicast discovery, and the certificate
formats the client accepts.

For a quick-start "just show me the code" version, see the
[README](README.md). For end-to-end runnable samples, see
[`ZenohJavaPub.java`](src/main/java/sample/zenoh/ZenohJavaPub.java),
[`ZenohJavaSub.java`](src/main/java/sample/zenoh/ZenohJavaSub.java),
[`ZenohJavaScout.java`](src/main/java/sample/zenoh/ZenohJavaScout.java),
[`ZenohJavaTlsPub.java`](src/main/java/sample/zenoh/ZenohJavaTlsPub.java)
(mTLS publisher with QoS support), and
[`ZenohJavaTlsSub.java`](src/main/java/sample/zenoh/ZenohJavaTlsSub.java)
(mTLS subscriber + topic-discovery mode).

---

## Endpoint syntax

Both client classes take a single `connectEndpoint(String)` in either
the classic Zenoh form or a URI:

| Scheme | Classic form         | URI form                        | Transport      | TLS args required |
|--------|----------------------|---------------------------------|----------------|-------------------|
| `tcp`  | `tcp/host:port`      | n/a                             | Plain TCP      | no                |
| `tls`  | `tls/host:port`      | n/a                             | TCP + TLS      | see below         |
| `ws`   | `ws/host:port`       | `ws://host:port/path`           | WebSocket      | no                |
| `wss`  | `wss/host:port`      | `wss://host:port/path`          | WebSocket + TLS| see below         |

Any other scheme throws `IOException("unsupported endpoint scheme …")`.

The scout is different: it does NOT take a `connectEndpoint`. It joins
a UDP multicast group (default `224.0.0.224:7446`) and never opens a
TCP/TLS session. See [Builder options: Scout](#builder-options-scout).

---

## Builder options: Publisher

`PureJavaZenohPublisher.builder()`:

| Method                                    | Default                        | Purpose |
|-------------------------------------------|--------------------------------|---------|
| `connectEndpoint(String)`                 | *(required)*                   | Router endpoint. See table above. |
| `keyExpr(String)`                         | `demo/example/zenoh-java`      | Base key expression that `publish(byte[])` sends to. |
| `org(String)`                             | `""`                           | Optional key-expression prefix; effective key becomes `org/keyExpr` via `KeyExpr.resolveKey`. |
| `rootCaCertPath(String)`                  | `""` (JVM default trust store) | Trust anchor for the router's cert. PEM or PKCS12, auto-detected by extension. |
| `clientCertPath(String)`                  | `""`                           | Client cert chain for mTLS. PEM `.pem`/`.crt`/`.cer`, or a PKCS12 `.p12`/`.pfx`. |
| `clientKeyPath(String)`                   | `""`                           | Client private key for mTLS. PEM `.key`/`.pem`, or same `.p12` as `clientCertPath`. |
| `keyStorePassword(char[])`                | `"changeit"`                   | Password for PKCS12 trust and key stores. Ignored for PEM. |
| `verifyHostname(boolean)`                 | `true`                         | Verify the router's cert SAN against the endpoint host. Turn off ONLY for lab/dev. |
| `trustAllServers(boolean)`                | `false`                        | Skip server CA and hostname validation while keeping mTLS client cert presentation active. Mutually exclusive with `rootCaCertPath`. |
| `leaseMs(long)`                           | `ZenohSession.DEFAULT_LEASE_MS`| Session lease (keepalive interval). |
| `handshakeTimeoutMs(int)`                 | `10000`                        | Socket connect, TLS handshake, and Zenoh INIT/OPEN timeout in milliseconds. |
| `autoReconnect(boolean)`                  | `true`                         | Automatically reconnect in the background after an unexpected drop or missed router keepalives. |
| `reconnectInitialDelayMs(long)`           | `500`                          | Initial backoff delay before the first reconnect attempt. |
| `reconnectMaxDelayMs(long)`               | `30000`                        | Cap on exponential backoff between reconnect attempts. |
| `defaultQos(Qos)`                         | `Qos.DEFAULT` (no ext emitted) | Publisher-scope default `Qos`; applies to every `publish(...)` unless overridden per call. |
| `defaultPriority(Priority)`               | `Priority.DATA`                | Sugar for `defaultQos(Qos.of(p))`. |
| `autoTimestamp(boolean)`                  | `false`                        | If `true`, stamp every publish with a fresh `Timestamp` (`now()` + session ZID). |
| `originNodeId(long)`                      | `0` (no ext emitted)           | Publisher-scope u32 origin routing id. |

### QoS / Timestamp / NodeId in one page

Every `PureJavaZenohPublisher.publish(...)` call now supports opt-in
QoS / Timestamp / NodeId extensions. If you never touch these APIs,
the wire is byte-for-byte identical to previous versions of this
client.

**Publish overloads:**

```java
pub.publish(byte[]);                                    // uses builder defaults
pub.publish(String subKey, byte[]);                     // uses builder defaults
pub.publish(String subKey, byte[], Qos);                // override QoS only
pub.publish(String subKey, byte[], Priority);           // override priority only
pub.publish(String subKey, byte[], Qos, Timestamp, long); // full fidelity
```

**Priority values** (`io.mdudel.zenoh.purejava.wire.Priority`,
matching Rust ordinals 0..7):

| Java enum          | Wire value | Zenoh Display   | CLI parse form                 |
|--------------------|------------|-----------------|---------------------------------|
| `CONTROL`          | 0          | `control`         | `control`                       |
| `REAL_TIME`        | 1          | `real-time`       | `real_time` or `real-time`      |
| `INTERACTIVE_HIGH` | 2          | `interactive-high`| `interactive_high` (or dash)    |
| `INTERACTIVE_LOW`  | 3          | `interactive-low` | `interactive_low` (or dash)     |
| `DATA_HIGH`        | 4          | `data-high`       | `data_high` (or dash)           |
| `DATA` **(default)**| 5         | `data`            | `data`                          |
| `DATA_LOW`         | 6          | `data-low`        | `data_low` (or dash)            |
| `BACKGROUND`       | 7          | `background`      | `background`                    |

**`Qos` byte layout** (bit 7 -> bit 0): `0 | r | F | E | D | prio(3 bits)`
- bits 0..2: `Priority` (0..7)
- bit 3 (D_FLAG): `CongestionControl.BLOCK` (else `DROP`)
- bit 4 (E_FLAG): Express
- bit 5 (F_FLAG): reserved for unstable `BlockFirst` (not exposed)
- Reliability is **NOT** in this byte; it is per-subscription.

**Skip-when-default rules** (matching the Rust codec). Anything sitting
at its default emits nothing at all, so the Z-flag stays clear and no
extension bytes hit the wire:
- `Qos.DEFAULT` (or `null`) -> no QoS extension emitted (ext id 0x01).
- `Timestamp == null` -> no Timestamp extension emitted (ext id 0x02).
- `nodeId == 0` -> no NodeId extension emitted (ext id 0x03).

When present, extensions appear on the wire in ascending id order.

### CLI on `ZenohJavaPub`

All five flags are named (start with `--`), can appear in any
position, and do not break the existing positional contract:

```
--priority=<name>       control|real_time|...|background
--congestion=<drop|block>
--express               (bare = true; --express=false to turn off)
--auto-timestamp
--node-id=<u32>
```

Examples:

```
runPub.bat --priority=real_time tcp/[::1]:7447 skylord/tracks 10
runPub.bat --priority=control --express tcp/[::1]:7447 skylord/cmd 1
runPub.bat --priority=background --congestion=block tcp/[::1]:7447 bulk/dump 1
```

## Builder options: Subscriber

`PureJavaZenohSubscriber.builder()`:

The connection, TLS, and reconnect options are identical to the
publisher **minus `keyExpr`** (the subscriber takes the key expression
per-subscription, not at build time). Same defaults, same `org` prefix
behaviour. On reconnect, active subscriptions and topic discovery
interests are automatically re-declared on the new session. The three
`recordTopics*` options have no publisher equivalent.

| Method                                    | Default                        | Purpose |
|-------------------------------------------|--------------------------------|---------|
| `connectEndpoint(String)`                 | *(required)*                   | Router endpoint. |
| `org(String)`                             | `""`                           | Prefix applied to every `subscribe(keyExpr)` call. |
| `rootCaCertPath(String)`                  | `""` (JVM default)             | Trust anchor. |
| `clientCertPath(String)`                  | `""`                           | Client cert for mTLS. |
| `clientKeyPath(String)`                   | `""`                           | Client key for mTLS. |
| `keyStorePassword(char[])`                | `"changeit"`                   | PKCS12 password. |
| `verifyHostname(boolean)`                 | `true`                         | Hostname verification. |
| `trustAllServers(boolean)`                | `false`                        | Skip server CA and hostname validation (mTLS client cert still sent). Mutually exclusive with `rootCaCertPath`. |
| `leaseMs(long)`                           | `ZenohSession.DEFAULT_LEASE_MS`| Session lease. |
| `handshakeTimeoutMs(int)`                 | `10000`                        | Socket connect, TLS handshake, and Zenoh INIT/OPEN timeout in milliseconds. |
| `autoReconnect(boolean)`                  | `true`                         | Automatically reconnect in the background and re-declare open subscriptions and discovery interests. |
| `reconnectInitialDelayMs(long)`           | `500`                          | Initial backoff delay before the first reconnect attempt. |
| `reconnectMaxDelayMs(long)`               | `30000`                        | Cap on exponential backoff between reconnect attempts. |
| `recordTopics(boolean)`                   | `false`                        | Record every topic seen for the life of the subscriber; read it back with `recordedTopics()`. |
| `recordTopicsPattern(String)`             | `"**"`                         | Key expression the recorder watches. Ignored unless `recordTopics` is set. |
| `recordTopicTraffic(boolean)`             | `true`                         | Whether the recorder also subscribes, to catch keys carrying data that nobody declared. Ignored unless `recordTopics` is set. |

## Builder options: Scout

`PureJavaZenohScout.builder()`:

The scout is a UDP multicast observer. No `connectEndpoint`, no TLS,
no session. All fields are optional; the defaults are the standard
Zenoh scouting group + a sensible active-mode cadence.

| Method                                    | Default                        | Purpose |
|-------------------------------------------|--------------------------------|---------|
| `mode(Mode)`                              | `Mode.ACTIVE`                  | `ACTIVE` = listen AND emit SCOUTs; `PASSIVE` = listen only. |
| `multicastAddress(String)`                | `"224.0.0.224"`                | Multicast group address. Change only for a non-standard deployment. |
| `multicastPort(int)`                      | `7446`                         | UDP port. Change only for a non-standard deployment. |
| `networkInterface(String)`                | auto-detect                    | Bind to a specific NIC by system name (`eth0`, `wg0`, `en0`, `utun0`). |
| `networkInterfaces(Collection<NetworkInterface>)` | auto-detect            | Explicit multi-NIC bind. If unset, every up + non-loopback + multicast-capable NIC is used. |
| `whatAmIMatcher(WhatAmIMatcher)`          | `WhatAmIMatcher.any()`         | Filter which roles you care about. Applied on emitted SCOUTs AND inbound HELLOs. |
| `role(WhatAmI)`                           | *(shortcut)*                   | Sugar for `whatAmIMatcher(WhatAmIMatcher.of(role))`. |
| `roles(Set<WhatAmI>)`                     | *(shortcut)*                   | Sugar for a multi-role matcher. |
| `scoutIntervalMillis(long)`               | `3000`                         | Time between active-mode SCOUT emissions. Minimum `250`. |
| `staleTimeoutMillis(long)`                | `15000`                        | Age at which a silent node fires `onExpire` and is dropped from the registry. Minimum `500`. |
| `protocolVersion(int)`                    | `0x09`                         | Protocol version placed in emitted SCOUTs. |
| `selfZid(ZenohId)`                        | *none*                         | Optional own ZID in SCOUTs; default omits it so the `I` flag stays 0. |
| `receiveBufferBytes(int)`                 | `65507`                        | Per-packet receive buffer (UDP max). |
| `listener(ScoutListener)`                 | *none*                         | Single listener attached at build time. For multiple, use `scout.addListener(...)`. |

**Mode semantics.** `ACTIVE` always includes listening, since SCOUT
replies arrive on the same socket. `PASSIVE` skips the SCOUT scheduler; you
only hear nodes that self-advertise. Some routers auto-advertise via
periodic multicast HELLO on their own, so passive discovery still
works against them, just slower.

---

## Certificate formats

The client auto-detects PEM vs PKCS12 by file extension. There is no
setting to choose the format: it is decided from the file name, so
just point at the right file.

| Extension                       | Treated as | Password used? |
|---------------------------------|------------|----------------|
| `.pem`, `.crt`, `.cer`, `.key`  | PEM        | no             |
| `.p12`, `.pfx`                  | PKCS12     | yes (`keyStorePassword`) |

Anything else throws `IOException` at `start()`.

### Trust store rules
- `rootCaCertPath` empty → JVM default trust store (`$JAVA_HOME/lib/security/cacerts`).
- `rootCaCertPath` set to PEM → load one or more CA certs from that PEM (or bundle).
- `rootCaCertPath` set to PKCS12 → load as a trust-only PKCS12.

### Client keystore (mTLS) rules
Three legal shapes:

1. **PEM pair**: set both `clientCertPath` (`.pem`/`.crt`/`.cer`) and
   `clientKeyPath` (`.key`/`.pem`).
2. **PKCS12 combined**: set BOTH `clientCertPath` and `clientKeyPath`
   to the **same** `.p12` file.
3. **PKCS12 with one side set**: set exactly one of
   `clientCertPath` or `clientKeyPath` to a `.p12`; the client treats
   it as a combined keystore. Password: `keyStorePassword`.

Illegal shapes throw `IOException` at `start()` with an explicit
"you probably meant X" message.

---

## Examples

### 1. Plain TCP (no TLS)

```java
PureJavaZenohPublisher pub = PureJavaZenohPublisher.builder()
        .connectEndpoint("tcp/router.example:7447")
        .keyExpr("demo/telemetry")
        .build();
pub.start();
pub.publish("payload".getBytes(StandardCharsets.UTF_8));
pub.stop();
```

### 2. TLS with a private CA (PEM)

```java
PureJavaZenohSubscriber sub = PureJavaZenohSubscriber.builder()
        .connectEndpoint("tls/router.example:7447")
        .rootCaCertPath("/etc/pki/private-ca.pem")
        .build();
sub.start();
sub.subscribeAndConsume("demo/**", s ->
        System.out.println(s.key() + " -> " + s.payloadAsString()));
```

### 3. TLS with the JVM's default trust store

Omit `rootCaCertPath` entirely. Useful when the router presents a cert
chain that a public CA (already in `cacerts`) can validate.

```java
PureJavaZenohPublisher pub = PureJavaZenohPublisher.builder()
        .connectEndpoint("tls/router.public.example:7447")
        .keyExpr("demo/greeting")
        .build();
pub.start();
```

### 4. mTLS with a PEM pair

```java
PureJavaZenohPublisher pub = PureJavaZenohPublisher.builder()
        .connectEndpoint("tls/router.example:7447")
        .rootCaCertPath("/etc/pki/router-ca.pem")
        .clientCertPath("/etc/pki/client.pem")
        .clientKeyPath ("/etc/pki/client.key")
        .keyExpr("demo/telemetry")
        .build();
pub.start();
```

### 5. mTLS with a combined PKCS12

Same `.p12` referenced from both sides; password picked from
`keyStorePassword`.

```java
PureJavaZenohPublisher pub = PureJavaZenohPublisher.builder()
        .connectEndpoint("tls/router.example:7447")
        .rootCaCertPath  ("/etc/pki/router-ca.p12")   // trust
        .clientCertPath  ("/etc/pki/client.p12")      // key material
        .clientKeyPath   ("/etc/pki/client.p12")      // same file
        .keyStorePassword("s3cret".toCharArray())
        .keyExpr("demo/telemetry")
        .build();
pub.start();
```

### 6. WebSocket, plaintext

```java
PureJavaZenohSubscriber sub = PureJavaZenohSubscriber.builder()
        .connectEndpoint("ws://router.example:8000/zenoh")
        .build();
sub.start();
```

### 7. WebSocket over TLS (wss) with mTLS

```java
PureJavaZenohPublisher pub = PureJavaZenohPublisher.builder()
        .connectEndpoint("wss://router.example:8443/zenoh")
        .rootCaCertPath("/etc/pki/router-ca.pem")
        .clientCertPath("/etc/pki/client.pem")
        .clientKeyPath ("/etc/pki/client.key")
        .keyExpr("demo/telemetry")
        .build();
pub.start();
```

### 8. Lab / dev: skip hostname verification

**Never do this against production.** Only useful when the router
presents a cert whose SAN doesn't match the endpoint you're using
(e.g. connecting via a jump host).

```java
PureJavaZenohSubscriber sub = PureJavaZenohSubscriber.builder()
        .connectEndpoint("tls/10.0.0.5:7447")
        .rootCaCertPath("/etc/pki/router-ca.pem")
        .verifyHostname(false)
        .build();
```

### 9. Scout: active discovery of any nearby node

```java
PureJavaZenohScout scout = PureJavaZenohScout.builder()
        .listener(new ScoutListener() {
            @Override public void onDiscover(DiscoveredNode n) {
                System.out.println("+ " + n.role() + " " + n.zid()
                        + " at " + n.bestLocator());
            }
            @Override public void onExpire(DiscoveredNode n) {
                System.out.println("- " + n.zid() + " gone");
            }
        })
        .build();
scout.start();
```

All defaults: active mode, 3-second SCOUT interval, 15-second stale
timeout, any role, `224.0.0.224:7446`, every up + multicast-capable
NIC. `onDiscover` fires the first time each ZID is seen; `onUpdate`
fires on later HELLOs from a known ZID; `onExpire` fires after
`staleTimeoutMillis` with no HELLO.

### 10. Scout: passive listen-only, routers only

```java
PureJavaZenohScout scout = PureJavaZenohScout.builder()
        .mode(PureJavaZenohScout.Mode.PASSIVE)
        .role(WhatAmI.ROUTER)                      // filter
        .listener(listener)
        .build();
scout.start();
```

Emits nothing on the wire. Only hears nodes that auto-advertise on
their own via periodic multicast HELLO. The role filter drops HELLOs
from peers and clients before the listener sees them.

### 11. Scout: bind to a specific NIC (VPN)

```java
PureJavaZenohScout scout = PureJavaZenohScout.builder()
        .networkInterface("wg0")                   // WireGuard interface
        .scoutIntervalMillis(1_000)                // aggressive
        .staleTimeoutMillis(5_000)                 // tight eviction
        .listener(listener)
        .build();
scout.start();
```

Useful when the box has multiple NICs and you only want to scout the
VPN subnet, not the LAN. Also handy on single-host tests where the
router is on `wg0` / `utun0` so scout and router share a NIC that
actually carries multicast.

### 12. Scout: snapshot pull-API alongside callbacks

```java
PureJavaZenohScout scout = PureJavaZenohScout.builder()
        .listener(liveListener)                    // real-time stream
        .build();
scout.start();

// Any time later, from any thread, ask "what do you currently know?"
for (DiscoveredNode n : scout.snapshot()) {
    System.out.println(n.role() + " " + n.zid() + " " + n.locators());
}

// Point lookup by ZID
Optional<DiscoveredNode> node = scout.get(someZid);

// Force one SCOUT out immediately, ignoring the interval
scout.scoutNow();
```

Callbacks and `snapshot()` are both available on the same scout
instance. Use whichever fits your UI model, or use both.

---

## Publisher API: beyond `start()` / `publish()`

| Method                                    | Returns  | Notes |
|-------------------------------------------|----------|-------|
| `publish(byte[] data)`                    | `void`   | Publishes to the effective key (`org/keyExpr`). |
| `publish(String subKey, byte[] data)`     | `void`   | Publishes to `effectiveKeyExpr/subKey` (single session, many keys). |
| `publishString(String subKey, String s)`  | `void`   | UTF-8 convenience wrapper. |
| `getSentCount()`                          | `long`   | Monotonic counter, best-effort. |
| `getLastSendMs()`                         | `long`   | `System.currentTimeMillis()` of last successful publish. |
| `getEffectiveKeyExpr()`                   | `String` | Result of `KeyExpr.resolveKey(org, keyExpr)`. |
| `isActive()`                              | `boolean`| `true` when the session state is `OPEN`. |
| `isReconnecting()`                        | `boolean`| `true` while the background reconnect loop is trying to restore a lost session. |
| `getReconnectCount()`                     | `long`   | Number of times the client has successfully reconnected after a drop. |
| `getLastError()`                          | `String` | Last recorded failure message, or `null`. |
| `stop()` / `close()`                      | `void`   | Sends CLOSE, tears down transport. Safe to call more than once (no-op after the first). Implements `AutoCloseable`. |

---

## Subscriber API: beyond `start()` / `subscribeAndConsume()`

The subscriber gives you two ways to receive samples:

- **Push (callback)**: you hand in a function, and the client calls it
  for every sample. Zero threading code on your side.
- **Pull (loop)**: you get a `Subscription` handle and call
  `take()` / `poll(...)` on it yourself.

Both use the same underlying queue. Pick whichever fits your app.

### Push style: your own callback function

`subscribeAndConsume(keyExpr, callback)` IS the callback path. The
second argument is any `Consumer<Sample>`, meaning a plain lambda, a
method reference, or a class that implements the interface. The client
spins up a daemon thread and calls your function once per sample; the
`subscribeAndConsume` call itself returns immediately.

```java
// Lambda form -- what the sample uses.
subscriber.subscribeAndConsume("demo/**", sample ->
        System.out.println(sample.key() + " -> " + sample.payloadAsString()));

// Method reference to your own handler.
subscriber.subscribeAndConsume("demo/**", MyApp::handleSample);

// Or a full class if the handler carries state.
subscriber.subscribeAndConsume("demo/**", new Consumer<Sample>() {
    @Override public void accept(Sample s) {
        myBuffer.add(s);
        myMetrics.increment();
    }
});
```

Rules for the callback:
- It runs on the subscription's daemon thread, NOT the caller's.
- Don't block inside it: slow callbacks back up the inbound queue and
  eventually stall the whole session. If work is heavy, hand samples
  off to your own `ExecutorService` inside the callback.
- Exceptions thrown from the callback are logged and swallowed; the
  subscription keeps running.

If you want the same push behaviour but already have a `Subscription`
handle from `subscribe(keyExpr)`, call `sub.forEach(callback)`; it
does exactly what `subscribeAndConsume` does under the hood.

### Pull style (caller drives the loop)

```java
Subscription sub = subscriber.subscribe("demo/**");
while (running) {
    Sample s = sub.take();              // blocks
    // Sample s = sub.poll(500, TimeUnit.MILLISECONDS);  // or with timeout
    myOwnHandler(s.key(), s.payload()); // <- your code, whatever you call it
}
sub.close();
```

`Subscription` methods:

| Method                              | Returns  | Notes |
|-------------------------------------|----------|-------|
| `take()`                            | `Sample` | Blocks until a sample arrives. Throws `InterruptedException`. |
| `poll(long timeout, TimeUnit unit)` | `Sample` | Returns `null` on timeout. |
| `forEach(Consumer<Sample>)`         | `void`   | Push-style; starts a daemon thread pumping samples into the callback. `subscribeAndConsume` calls this internally. |
| `receivedCount()`                   | `long`   | Cumulative for THIS subscription. |
| `isOpen()`                          | `boolean`| |
| `close()`                           | `void`   | Sends UNDECLARE_SUBSCRIBER, drains the queue. Safe to call more than once. |
| `id()` / `keyExpr()`                | `long` / `KeyExpr` | Diagnostic. |

`Sample`:

| Method             | Returns    | Notes |
|--------------------|------------|-------|
| `key()`            | `String`   | Full resolved key the router matched. |
| `payload()`        | `byte[]`   | Returns a defensive clone; safe to mutate. |
| `payloadAsString()`| `String`   | UTF-8 decode. |
| `encoding()`       | `Encoding` | Encoding hint from the sender (may be null / unknown). |
| `timestamp()`      | `Timestamp`| HLC timestamp from `Put` (or `Push` ext fallback), or `null`. |
| `timestampStack()` | `TimestampStack` | Zenoh 1.10+ hop-by-hop latency stack from `Push` ext `0x07`, or `null`. |

### Topic discovery (find what's out there)

```java
try (PureJavaZenohSubscriber.TopicDiscovery td =
         subscriber.discoverTopics("demo/**", new PureJavaZenohSubscriber.TopicListener() {
             @Override public void onTopicDeclared(String key, long id) {
                 System.out.println("+ " + key);
             }
             @Override public void onTopicUndeclared(long id) {
                 System.out.println("- id=" + id);
             }
             @Override public void onDiscoveryComplete() {
                 System.out.println("(replay done, watching live)");
             }
         })) {
    Thread.sleep(30_000);
}
```

- Fires once per `DeclareSubscriber` the router knows about matching
  the pattern, then `onDiscoveryComplete()`, then live add/remove
  events until you `close()` the returned handle.
- Shows **subscriptions**, not publishers. If nobody is subscribing
  to a key, it won't appear here even if there is an active publisher.
  To catch publishers, subscribe to `**` and observe `Sample.key()`.
- Sugar: `discoverAllTopics(listener)` is exactly
  `discoverTopics("**", listener)`.
- Need a synchronous one-shot snapshot of declared subscribers right
  now? Call `listTopicsNow(pattern, timeoutMs)` or
  `listAllTopicsNow(timeoutMs)`. It sends an `INTEREST` in `CURRENT`
  mode, collects every `DeclareSubscriber` until `DeclareFinal` (or
  timeout), and returns `List<Topic>`.
- This is the low-level subscriber-declaration API. If you want a
  merged list that also covers queryables, liveliness tokens, and
  observed traffic, go to `listTopics` or `topics` below.

### Topic registry (a list of active topics, as data)

Zenoh has no topic registry of its own. So "what topics are active"
isn't a question you can look up, it's one you have to assemble out of
several partial views. That's what these calls do, and they tell you
where every entry came from.

```java
// Always-on: record everything for the life of the subscriber.
PureJavaZenohSubscriber subscriber = PureJavaZenohSubscriber.builder()
        .connectEndpoint("tls/host:7447")
        .recordTopics(true)
        .build();
subscriber.start();
// ... any time later, non-blocking ...
List<TopicInfo> everything = subscriber.recordedTopics();
List<TopicInfo> stillThere = subscriber.topicRegistry().activeOnly();

// One-shot: block for a bounded window, then return the merged list.
List<TopicInfo> topics = subscriber.listTopics("**", Duration.ofSeconds(5));

// Live: poll a registry for as long as you keep it open.
try (TopicRegistry registry = subscriber.topics("demo/**", true)) {
    registry.awaitCurrent(Duration.ofSeconds(2));
    List<TopicInfo> now = registry.snapshot();
}
```

`TopicInfo` is an immutable record: `keyExpr()`, `sources()`,
`activeSources()`, `firstSeenMs()`, `lastSeenMs()`, `sampleCount()`,
plus the helpers `active()`, `hasTraffic()` and `isDeclarationOnly()`.
Snapshots come back sorted by key expression.

`sources()` never shrinks. It's every channel that's seen the topic
since the registry picked it up. `activeSources()` is the subset whose
evidence still holds, and `active()` is just
`!activeSources().isEmpty()`. `lastSeenMs()` only moves on positive
evidence, so a withdrawal won't touch it. On a dead topic that tells
you when it was last genuinely there.

Here's what each `TopicSource` is actually worth:

| Source | Proves | Blind to |
| --- | --- | --- |
| `DECLARED_SUBSCRIBER` | Someone is listening on this key. | A key with a publisher but no subscriber. |
| `DECLARED_QUERYABLE` | Someone answers queries on this key. | Everything that isn't a queryable. |
| `LIVENESS_TOKEN` | A peer is explicitly saying "I'm alive here". | Apps that never declare tokens. |
| `OBSERVED_TRAFFIC` | Data is really flowing on this key. | Any topic that stayed quiet while you watched. |

- `recordTopics(true)` on the builder is the one you want. `start()`
  opens a cumulative registry and leaves it running, so
  `recordedTopics()` comes back instantly with everything seen since
  start, dead topics included. Tune it with `recordTopicsPattern`
  (default `**`) and `recordTopicTraffic` (default `true`). Same thing
  at runtime via `startRecordingTopics()` / `stopRecordingTopics()` /
  `isRecordingTopics()`, and `stop()` cleans up after you. Can't open
  the registry? `start()` logs a WARNING and carries on, and
  `recordedTopics()` throws `IllegalStateException` instead of handing
  back an empty list that lies to you.
- `topics(pattern, observeTraffic)` fires off one `CURRENT_FUTURE`
  INTEREST covering subscribers, queryables, and tokens, then keeps the
  registry current as declarations come and go. Pass
  `observeTraffic = true` and it also opens a real subscription on the
  pattern to count the keys that show up.
- Registries are **live** or **cumulative**. Live drops a topic the
  moment its last declaration is withdrawn. Cumulative never drops
  anything, it just flags departures with `active() == false`.
  `topics(pattern, observeTraffic)` gives you live, the recorder uses
  cumulative, and the 3-arg
  `topics(pattern, observeTraffic, cumulative)` lets you pick.
  Observed traffic sticks in both, because a message that really
  arrived isn't something a later event gets to undo.
- `observeTraffic = true` on a broad pattern drags in every matching
  message just to read its key. An ACL might also let you discover but
  not subscribe. Pass `false` and you stay passive.
- `listTopics(pattern, timeout)` is `topics(pattern, true)` plus a
  bounded wait. Waits for the router's replay, spends whatever's left
  of the budget watching traffic, closes up, hands you the snapshot.
  `listAllTopics(timeout)` is the `"**"` shorthand.
- You can't swap that timeout for a "done" signal, and it's worth
  understanding why. Declaration replay does finish. Traffic
  observation never will, because a silent topic and a nonexistent one
  look exactly the same from here. **Every result is a lower bound.
  Not being in the list proves nothing.**
- Key expressions come back fully resolved. Routers intern long keys
  and then ship a `(scope, suffix)` pair on the wire, and the registry
  expands the alias for you. Never saw the mapping? That entry gets
  logged at WARNING and dropped, rather than handed to you as a
  truncated fragment you'd have no way to spot.
- Set `org` on the builder and it gets prepended to the pattern, same
  as `subscribe(...)`.
- All of this rides your normal session, so it behaves the same over
  TCP, TLS, mTLS, and WebSocket. No admin space, no REST plugin.

---

## Scout API: beyond `start()`

Once `scout.start()` has returned, the useful surface is small:

| Method                                  | Purpose |
|-----------------------------------------|---------|
| `snapshot()`                            | Immutable list of the current registry, ordered by `firstSeen`. Safe from any thread. |
| `get(ZenohId)`                          | `Optional<DiscoveredNode>` point-lookup by ZID. |
| `scoutNow()`                            | Emit one SCOUT immediately, regardless of mode/interval. No-op if not started. |
| `addListener(ScoutListener)`            | Attach another listener at runtime. Multiple listeners get each event in registration order. |
| `removeListener(ScoutListener)`         | Detach a listener. |
| `scoutsSent()` / `hellosParsed()` / `hellosMalformed()` | Counters for smoke-tests / health checks. `malformed` should stay `0` against any spec-compliant router. |
| `mode()`                                | Current mode (immutable after `build()`). |
| `close()`                               | Idempotent shutdown: stops the scheduler, closes each socket, joins the reader threads. |

### DiscoveredNode fields

A `DiscoveredNode` is an immutable record; every listener callback and
every `snapshot()` entry gives you the same shape:

| Field              | Type                 | Notes |
|--------------------|----------------------|-------|
| `zid()`            | `ZenohId`            | The registry key. Two nodes with the same ZID are the same node. |
| `role()`           | `WhatAmI`            | `ROUTER`, `PEER`, or `CLIENT`. |
| `locators()`       | `List<String>`       | Endpoint strings like `tcp/host:7447`. Empty if the HELLO had L=0 (source address is the implicit locator). |
| `source()`         | `InetSocketAddress`  | UDP source the HELLO arrived from. |
| `protocolVersion()`| `int`                | Zenoh protocol version byte from the HELLO (currently `0x09`). |
| `firstSeen()`      | `Instant`            | Preserved across updates. |
| `lastSeen()`       | `Instant`            | Refreshed on every HELLO. |
| `bestLocator()`    | `String`             | First explicit locator, or a synthesised `tcp/<source-host>:7447` fallback. Handy for feeding straight into `PureJavaZenohPublisher.connectEndpoint(...)`. |

### Multicast gotchas

- **127.0.0.1 does NOT carry multicast on any OS.** The scout skips
  loopback automatically. On a single-host setup put both the router
  and the scout on the same real NIC or VPN.
- **Windows**: allow inbound UDP on `java.exe`; network profile must
  be Private, not Public.
- **Containers**: K8s pods with /32 netmasks and hardened bastions
  often refuse IGMP entirely. If every NIC join fails, the scout
  throws `no multicast-capable network interfaces found`; there is
  nothing to do inside the JVM. Run on the host or attach a real /
  bridged NIC.

---

## Threading

All three client classes are safe to share across threads once `start()`
has returned:

- `publish(...)`: safe from any thread.
- `subscribe(...)`: safe from any thread; each returned `Subscription`
  has its own queue.
- `Subscription.take()` / `.poll()`: one consumer thread per
  subscription is the sane pattern; multiple consumers race on the
  same queue and each sample only goes to one of them.
- `Subscription.forEach(...)`: starts an internal daemon thread; do
  not block inside the callback (back-pressures the inbound queue).
- `scout.snapshot()` / `scout.get(...)`: safe from any thread.
- `ScoutListener` callbacks: fire on the scout's reader threads
  (one per NIC) under the registry lock. Per-ZID event order is
  guaranteed. Don't block inside the callback. Hand long work off to
  an executor.
- `close()` / `stop()`: safe to call from any thread, and safe to call
  more than once (extra calls are no-ops).

---

## Errors you will actually see

| Message (substring)                                                             | Cause / fix |
|---------------------------------------------------------------------------------|-------------|
| `connectEndpoint is required`                                                   | Builder was built without `connectEndpoint(...)`. |
| `unsupported endpoint scheme '…'`                                               | Typo or unsupported proto. Only `tcp`/`tls`/`ws`/`wss` are legal. |
| `session open failed: handshake failure: connect failed to tcp`                 | Router unreachable. Windows: try `tcp/[::1]:7447`; see the class Javadoc on the sample. |
| `session open failed: InitAck not received`                                     | You connected `tls/...` to a plaintext router, or `tcp/...` to a TLS router. Match the scheme to the router config. |
| `rootCaCertPath must end in .pem/.crt/.cer (PEM) or .p12/.pfx (PKCS12)`         | Unknown extension: rename or convert. |
| `for PKCS12 client keystore, set clientCertPath and clientKeyPath to the SAME .p12 file` | Point both at the one `.p12` (or leave one empty). |
| `PEM client authentication requires BOTH clientCertPath AND clientKeyPath`      | You gave a `.pem` cert without the matching `.key`. |
| `PureJavaZenohPublisher is not started`                                         | Called `publish` before `start()`, or after `stop()`. |
| `PureJavaZenohScout.start(): no multicast-capable network interfaces found`     | No suitable NIC on this host. Loopback is skipped because it does not carry multicast. Run on the host, attach a real / bridged NIC, or explicitly set `.networkInterface(...)`. |
| `PureJavaZenohScout.start(): could not join multicast group on any interface`   | Every NIC join failed. Common causes: K8s pod with /32 netmask; container with IGMP blocked; Windows firewall dropping UDP `7446`. Not fixable inside the JVM. |
| `scoutIntervalMillis must be >= 250`                                            | Below the minimum sanity floor for SCOUT emit rate. Raise the value. |
| `staleTimeoutMillis must be >= 500`                                             | Below the minimum sanity floor for stale-eviction. Raise the value. |
| `WhatAmIMatcher: at least one role bit must be set`                             | Empty role set. Pass at least one of `router` / `peer` / `client`, or use `WhatAmIMatcher.any()`. |

---

## What is NOT (yet) exposed on the client class

For advanced TLS settings (enabled protocols, cipher suites, PKCS11)
you drop below the client class and build a `TlsConfig` directly, then
construct `TlsTransport` / `WsTransport` by hand. See
`TlsConfig.Builder` in the source
(`src/main/java/io/mdudel/zenoh/purejava/transport/TlsConfig.java`); the
builder methods there include `enabledProtocols(...)`,
`enabledCipherSuites(...)`, `handshakeTimeoutMs(...)`,
`needClientAuth(...)`, `trustStoreType(...)`, `keyStoreType(...)`.

If you find yourself needing one of these often, ping mdudel to
promote it onto the client builder, or open an issue on the repo;
anybody is welcome to. Response is not guaranteed to be timely: this
is coded at home, in my underwear, while drinking beer.

---

## What is missing vs the official Zenoh client

This pure-Java client covers the everyday publish / subscribe use case
against a Zenoh 1.x router. It is intentionally NOT a feature-complete
replacement for the official Rust/JNI Zenoh client. If your app needs
any of the items below, use the JNI-backed sibling in
[java-zenoh-publisher](https://github.com/mdudel/java-zenoh-publisher)
instead.

**Transports not supported:**
- **QUIC** (`quic/`, `quic://`): official Zenoh supports QUIC as a
  first-class transport; this client does not.
- **UDP unicast session transport**: the official client can peer
  over UDP for the session data plane; this client is TCP/TLS/WS/WSS
  only for sessions. UDP multicast IS used, but only by
  `PureJavaZenohScout` for the SCOUT / HELLO discovery control plane.
- **Unix domain sockets** (`unixsock-stream/...`).
- **Serial / VSOCK** and other exotic transports the Rust client
  exposes via feature flags.

**Zenoh features not implemented:**
- **Peer mode**: this client only speaks Zenoh **client** mode
  (connects to a router). It cannot act as a peer or a router itself.
  The scout is a passive multicast observer, not a peer. It never
  joins the mesh as a session.
- **Gossip discovery**: `PureJavaZenohScout` decodes direct multicast
  HELLOs only; it does not parse peer-to-peer gossip about other
  peers. For a full mesh view use the JNI sibling.
- **Queryables and `get()` queries**: you can publish and subscribe,
  but you cannot serve or issue Zenoh queries.
- **Liveliness tokens**: declare / undeclare liveliness is not
  exposed.
- **Storage / replication / alignment**: no built-in storage
  backends, no replication protocol, no eventual-consistency alignment.
- **Attachments** on publications (per-sample metadata beyond payload
  + encoding).
- **Reliability settings** on publish / subscribe: samples go with
  router defaults (priority and congestion-control ARE supported via
  `Qos`).
- **Batching / compression**: samples are sent one PUSH per call;
  the official client can batch and optionally compress.
- **Access-control / authentication tokens** beyond mTLS: no
  username/password auth, no OIDC.
- **Shared-memory transport**: the SHM optimisation is native-only.

**Wire-protocol coverage:**
- Implements Zenoh 1.x INIT / OPEN / CLOSE / KEEPALIVE / FRAME / PUSH /
  DECLARE (subscribers, plus decoding queryable and token declarations
  for discovery) / UNDECLARE / INTEREST (for topic discovery).
  Everything else is out of scope.
- Extension fields on messages are decoded when needed and otherwise
  passed through unchanged; unknown extensions do not fail parsing.

**When to use which:**

| You need…                                       | This client | JNI (official) |
|-------------------------------------------------|:-----------:|:--------------:|
| Publish + subscribe over TCP/TLS/WS/WSS         | ✅          | ✅             |
| mTLS with PEM or PKCS12                         | ✅          | ✅             |
| Any-JDK-17 platform (Apple Silicon, ARM, etc.)  | ✅          | ⚠ x86_64 only |
| Zero native binaries / accreditable source-only | ✅          | ❌             |
| Multicast SCOUT / HELLO node discovery          | ✅          | ✅             |
| Peer / gossip discovery                         | ❌          | ✅             |
| QUIC / UDP session transport                    | ❌          | ✅             |
| Peer or router mode                             | ❌          | ✅             |
| Queryables + get queries                        | ❌          | ✅             |
