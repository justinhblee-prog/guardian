import struct,pytest
from dns_engine.rules import DomainRules
from dns_engine.wire import DnsFormatError,make_nxdomain,make_servfail,parse_question,response_matches
def recv_exact(sock,length):
    chunks=[]
    while length:
        part=sock.recv(length)
        if not part: raise OSError("socket closed early")
        chunks.append(part); length-=len(part)
    return b"".join(chunks)
def query(name="ads.example",ident=0x1234):
    labels=b"".join(bytes([len(p)])+p.encode("ascii") for p in name.split("."))+b"\0"
    return struct.pack("!HHHHHH",ident,0x0100,1,0,0,0)+labels+struct.pack("!HH",1,1)
def test_block_allow_suffix_precedence():
    r=DomainRules(); r.add_block("ads.example"); r.add_allow("safe.ads.example")
    assert r.is_blocked("x.ads.example") and not r.is_blocked("safe.ads.example") and not r.is_blocked("x.safe.ads.example")
def test_query_parse_and_nxdomain():
    q=query(); assert parse_question(q)[:3]==("ads.example",1,1)
    a=make_nxdomain(q); assert a[:2]==q[:2] and a[2]&0x80 and a[3]&15==3 and a[12:]==q[12:]
def test_upstream_response_identity():
    q=query(); good=bytearray(q); good[2]=0x81
    assert response_matches(q,bytes(good))
    bad=bytearray(good); bad[0]^=1; assert not response_matches(q,bytes(bad))
def test_malformed_packets_rejected():
    with pytest.raises(DnsFormatError): parse_question(b"short")
    loop=struct.pack("!HHHHHH",1,0,1,0,0,0)+b"\xc0\x0c"+b"\0\1\0\1"
    with pytest.raises(DnsFormatError): parse_question(loop)
def test_adblock_and_hosts_rules():
    r=DomainRules.from_text("! comment\n||ads.example^\n@@||allowed.ads.example^\n0.0.0.0 tracker.example\n")
    assert r.is_blocked("sub.ads.example") and not r.is_blocked("allowed.ads.example") and r.is_blocked("tracker.example")


def test_loopback_proxy_blocks_udp_query_without_upstream():
    import socket
    from dns_engine.proxy import DnsProxy
    rules=DomainRules(); rules.add_block("ads.example")
    proxy=DnsProxy(rules,listen=("127.0.0.1",0)); proxy.start()
    try:
        port=proxy._servers[0].server_address[1]
        with socket.socket(socket.AF_INET,socket.SOCK_DGRAM) as client:
            client.settimeout(2); client.sendto(query("cdn.ads.example"),("127.0.0.1",port)); response,_=client.recvfrom(512)
        assert response[3]&0x0f==3 and proxy.blocked_count==1
    finally: proxy.stop()


def test_servfail_response_uses_rcode_two():
    response=make_servfail(query("normal.example"))
    assert response[2]&0x80 and response[3]&15==2

def test_loopback_proxy_blocks_tcp_query_without_upstream():
    import socket
    from dns_engine.proxy import DnsProxy
    rules=DomainRules(); rules.add_block("ads.example")
    proxy=DnsProxy(rules,listen=("127.0.0.1",0)); proxy.start()
    try:
        port=proxy._tcp_servers[0].server_address[1]
        with socket.create_connection(("127.0.0.1",port),timeout=2) as client:
            packet=query("cdn.ads.example"); client.sendall(struct.pack("!H",len(packet))+packet)
            size=struct.unpack("!H",recv_exact(client,2))[0]; response=recv_exact(client,size)
        assert response[3]&15==3 and proxy.blocked_count==1
    finally: proxy.stop()

def test_loopback_proxy_returns_servfail_on_upstream_failure():
    import socket
    from dns_engine.proxy import DnsProxy
    proxy=DnsProxy(DomainRules(),listen=("127.0.0.1",0))
    proxy.forward=lambda packet: (_ for _ in ()).throw(OSError("upstream unavailable"))
    proxy.start()
    try:
        port=proxy._udp_servers[0].server_address[1]
        with socket.socket(socket.AF_INET,socket.SOCK_DGRAM) as client:
            client.settimeout(2); client.sendto(query("normal.example"),("127.0.0.1",port)); response,_=client.recvfrom(512)
        assert response[3]&15==2 and proxy.failed_count==1
    finally: proxy.stop()

def test_truncated_udp_upstream_retries_over_tcp():
    import socket,threading
    from dns_engine.proxy import DnsProxy
    tcp=socket.socket(socket.AF_INET,socket.SOCK_STREAM); tcp.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1); tcp.bind(("127.0.0.1",0)); tcp.listen(1)
    port=tcp.getsockname()[1]
    udp=socket.socket(socket.AF_INET,socket.SOCK_DGRAM); udp.bind(("127.0.0.1",port)); udp.settimeout(2)
    def udp_reply():
        packet,address=udp.recvfrom(4096); truncated=bytearray(packet); truncated[2]=0x83; truncated[3]=0x80; udp.sendto(truncated,address)
    def tcp_reply():
        conn,_=tcp.accept()
        with conn:
            size=struct.unpack("!H",recv_exact(conn,2))[0]; packet=recv_exact(conn,size)
            answer=bytearray(packet); answer[2]=0x81; answer[3]=0x80
            conn.sendall(struct.pack("!H",len(answer))+answer)
    threads=[threading.Thread(target=udp_reply),threading.Thread(target=tcp_reply)]
    for thread in threads: thread.start()
    try:
        proxy=DnsProxy(DomainRules(),upstreams=(("127.0.0.1",port),),listen=("127.0.0.1",0))
        response=proxy.forward(query("normal.example"))
        assert response[2]&0x02==0 and response[3]&15==0
    finally:
        udp.close(); tcp.close()
        for thread in threads: thread.join(timeout=2)


def flagged_response(packet,rcode=0,tc=False):
    answer=bytearray(packet); answer[2]=0x83 if tc else 0x81; answer[3]=0x80|rcode; return bytes(answer)


def udp_server(answer_for):
    import socket,threading
    sock=socket.socket(socket.AF_INET,socket.SOCK_DGRAM); sock.bind(("127.0.0.1",0)); sock.settimeout(2)
    hits=[]
    def serve():
        try:
            while True:
                packet,address=sock.recvfrom(4096); hits.append(packet)
                reply=answer_for(packet)
                if reply is not None: sock.sendto(reply,address)
        except socket.timeout: pass
        except OSError: pass
    thread=threading.Thread(target=serve,daemon=True); thread.start()
    return sock,thread,hits


@pytest.mark.parametrize("rcode",[2,5])
def test_servfail_and_refused_upstream_responses_fall_back_to_next_upstream(rcode):
    from dns_engine.proxy import DnsProxy
    first,first_thread,first_hits=udp_server(lambda packet: flagged_response(packet,rcode=rcode))
    second,second_thread,second_hits=udp_server(lambda packet: flagged_response(packet,rcode=0))
    try:
        proxy=DnsProxy(DomainRules(),upstreams=(("127.0.0.1",first.getsockname()[1]),("127.0.0.1",second.getsockname()[1])),listen=("127.0.0.1",0))
        response=proxy.forward(query("normal.example"))
        assert response[3]&15==0 and len(first_hits)==1 and len(second_hits)==1
    finally:
        first.close(); second.close(); first_thread.join(timeout=2); second_thread.join(timeout=2)


def test_nxdomain_upstream_response_is_returned_without_fallback():
    from dns_engine.proxy import DnsProxy
    first,first_thread,first_hits=udp_server(lambda packet: flagged_response(packet,rcode=3))
    second,second_thread,second_hits=udp_server(lambda packet: flagged_response(packet,rcode=0))
    try:
        proxy=DnsProxy(DomainRules(),upstreams=(("127.0.0.1",first.getsockname()[1]),("127.0.0.1",second.getsockname()[1])),listen=("127.0.0.1",0))
        request=query("missing.example",ident=0x4321)
        response=proxy.process_query(request)
        assert response[3]&15==3 and response[:2]==request[:2]
        assert len(first_hits)==1 and second_hits==[]
        assert proxy.forwarded_count==1 and proxy.failed_count==0
    finally:
        first.close(); second.close(); first_thread.join(timeout=2); second_thread.join(timeout=2)


def test_tcp_forward_returns_nxdomain_and_retries_only_resolver_errors():
    import socket,threading
    from dns_engine.proxy import DnsProxy
    server=socket.socket(socket.AF_INET,socket.SOCK_STREAM); server.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1)
    server.bind(("127.0.0.1",0)); server.listen(2); server.settimeout(2)
    port=server.getsockname()[1]; rcodes=[3,2]
    def serve():
        try:
            for rcode in rcodes:
                conn,_=server.accept()
                with conn:
                    size=struct.unpack("!H",recv_exact(conn,2))[0]; packet=recv_exact(conn,size)
                    answer=flagged_response(packet,rcode=rcode)
                    conn.sendall(struct.pack("!H",len(answer))+answer)
        except (OSError,socket.timeout): pass
    thread=threading.Thread(target=serve,daemon=True); thread.start()
    try:
        proxy=DnsProxy(DomainRules(),upstreams=(("127.0.0.1",port),),listen=("127.0.0.1",0))
        nxdomain=proxy._forward_tcp(query("missing.example"),"127.0.0.1",port)
        assert nxdomain[3]&15==3
        with pytest.raises(ValueError): proxy._forward_tcp(query("broken.example"),"127.0.0.1",port)
    finally:
        server.close(); thread.join(timeout=2)


def test_ipv6_upstream_dns_query():
    import socket,threading
    from dns_engine.proxy import DnsProxy
    upstream=socket.socket(socket.AF_INET6,socket.SOCK_DGRAM)
    try: upstream.bind(("::1",0))
    except OSError:
        upstream.close(); pytest.skip("IPv6 loopback is unavailable")
    port=upstream.getsockname()[1]
    def respond():
        packet,address=upstream.recvfrom(4096)
        answer=bytearray(packet); answer[2]=0x81; answer[3]=0x80
        upstream.sendto(answer,address)
    thread=threading.Thread(target=respond); thread.start()
    try:
        proxy=DnsProxy(DomainRules(),upstreams=(("::1",port),),listen=("127.0.0.1",0))
        response=proxy.forward(query("normal.example"))
        assert response[2]&0x80 and response[3]&15==0
    finally:
        upstream.close(); thread.join(timeout=2)
