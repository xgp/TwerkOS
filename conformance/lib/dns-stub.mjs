// A tiny DNS server for the domain-verification tests: answers TXT questions from a table, NXDOMAIN otherwise.
// The local environments are set to resolve through it (workos.dns_resolver = dns://host.docker.internal:5354).
import dgram from 'node:dgram';

function name(buf, off) {
  const labels = [];
  for (;;) { const len = buf[off++]; if (!len) break; labels.push(buf.toString('ascii', off, off + len)); off += len; }
  return { name: labels.join('.').toLowerCase(), end: off };
}

export async function startDnsStub(port = 5354) {
  const records = new Map();
  const queries = [];
  const sock = dgram.createSocket('udp4');
  sock.on('message', (msg, rinfo) => {
    const q = name(msg, 12);
    const qtype = msg.readUInt16BE(q.end);
    queries.push(q.name);
    const value = qtype === 16 ? records.get(q.name) : undefined;
    const question = msg.subarray(12, q.end + 4);
    const header = Buffer.alloc(12);
    msg.copy(header, 0, 0, 2);
    header.writeUInt16BE(value === undefined ? 0x8583 : 0x8580, 2); // response, authoritative, recursion available; NXDOMAIN or no error
    header.writeUInt16BE(1, 4);
    header.writeUInt16BE(value === undefined ? 0 : 1, 6);
    const parts = [header, question];
    if (value !== undefined) {
      const txt = Buffer.from(value, 'ascii');
      const rr = Buffer.alloc(12 + 1 + txt.length);
      rr.writeUInt16BE(0xc00c, 0); rr.writeUInt16BE(16, 2); rr.writeUInt16BE(1, 4); rr.writeUInt32BE(0, 6); rr.writeUInt16BE(txt.length + 1, 10);
      rr[12] = txt.length; txt.copy(rr, 13);
      parts.push(rr);
    }
    sock.send(Buffer.concat(parts), rinfo.port, rinfo.address);
  });
  await new Promise((resolve, reject) => { sock.once('error', reject); sock.bind(port, '0.0.0.0', resolve); });
  return { queries, txt: (n, v) => records.set(n.toLowerCase(), v), close: () => new Promise((r) => sock.close(r)) };
}
