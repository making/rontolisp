# Asking a listener whether a connection waits: evidence

What `runtime/RontoListeners` relies on. Javadoc (Java SE 25): `ServerSocket.setSoTimeout` (a timed `accept`
raises `SocketTimeoutException`, "though the ServerSocket is still valid"; the option is read when the accept
starts), `ServerSocket.accept` (interrupting a virtual thread in it closes the socket, with a
`SocketException`), `ServerSocket.getSoTimeout`. The rest was measured on Java 25.0.5.1, Linux
(`AcceptProbe.java`, `FdProbe.java`, outputs beside them):

| probe | question | answer |
|---|---|---|
| 1 | a timed accept of 1 ms, nothing there | `Accept timed out`, 1.4 ms (platform), 1.6 ms (virtual) |
| 2 | another thread waits in an accept with no limit | the timed one still ends in time; the other gets the next connection |
| 3, 4 | an interrupt during or before it | platform: the timeout alone; virtual: `Closed by interrupt`, listener closed |
| 5 | a connection in the queue | accepted at once |
| 6 | the listener closed meanwhile | `Socket closed`, later `Socket is closed` |
| 7 | the peer closed or reset before the accept | a socket whose read answers -1, or `Connection reset` |
| 8, 10 | what the peer of a connection nobody took reads | queue dropped at close: reset; taken, then closed: the end; with `SO_LINGER` 0: reset |
| 9 | 500 timed accepts | no descriptor left |
| 11 | a TLS listener | the same, with no handshake at the accept |
| 12 | `getSoTimeout` and `setSoTimeout` of a closed listener | `Socket is closed` |

Oracle for the wait: usocket 0.8.9 on SBCL 2.2.9, as a black box, prints what
`UsocketWaitFixture.THREADS_PROGRAM` and the listener half of its `PROGRAM` print here, but for the last peer's
error (its connection reset).
