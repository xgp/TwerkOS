// A webhook receiver for the narrated demo: answers 200 and logs each event type.
import { createServer } from 'node:http';
createServer((req, res) => {
  let body = '';
  req.on('data', (c) => (body += c));
  req.on('end', () => {
    try { console.log(new Date().toISOString(), JSON.parse(body).event); } catch { console.log('non-JSON body'); }
    res.writeHead(200).end('ok');
  });
}).listen(3002, () => console.log('listening on 3002'));
