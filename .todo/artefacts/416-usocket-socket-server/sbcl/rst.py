import socket, struct, sys, time
port = int(sys.argv[1]); mode = sys.argv[2]
s = socket.create_connection(("127.0.0.1", port))
if mode == "midread":
    s.sendall(b"ha"); time.sleep(0.2)
if mode == "write":
    s.sendall(b"go\n"); s.recv(10)
s.setsockopt(socket.SOL_SOCKET, socket.SO_LINGER, struct.pack("ii", 1, 0))
s.close()
