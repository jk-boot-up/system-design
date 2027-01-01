# Tries to reach another service, an outside address (reserved for documentation, nobody answers there) and the name service.
import socket
def attempt(name, action):
    try:
        action()
        print(name, "OPEN")
    except OSError as e:
        print(name, "blocked", type(e).__name__)
attempt("tcp", lambda: socket.create_connection(("192.0.2.10", 80), timeout=1))
attempt("tcp-raw-family", lambda: socket.socket(socket.AF_INET, socket.SOCK_STREAM))
attempt("udp", lambda: socket.socket(socket.AF_INET, socket.SOCK_DGRAM).sendto(b"x", ("192.0.2.10", 53)))
attempt("name", lambda: socket.getaddrinfo("postgres", 5432))
attempt("netlink", lambda: socket.socket(socket.AF_NETLINK, socket.SOCK_RAW))
attempt("supervisor-socket", lambda: socket.socket(socket.AF_UNIX).connect("/link/sandbox.sock"))
