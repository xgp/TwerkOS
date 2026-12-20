// Waits until TwerkOS answers the WorkOS API with the template's key: the server is up, and the
// template that creates the key has been applied. Exits 1 after two minutes.
//   TWERKOS_URL   default http://localhost:8080
const url = new URL('/organizations', process.env.TWERKOS_URL ?? 'http://localhost:8080');
const key = 'sk_test_TwerkOSCiKeyNotASecret00000000000';
const until = Date.now() + 120_000;
let last = 'no answer';
while (Date.now() < until) {
  try {
    const res = await fetch(url, { headers: { Authorization: `Bearer ${key}` } });
    if (res.ok) {
      console.log(`TwerkOS answers at ${url.origin}`);
      process.exit(0);
    }
    last = res.status === 401 ? '401: the key is refused (was the template applied? see the server log)' : `HTTP ${res.status}`;
  } catch (e) {
    last = e.cause?.code ?? e.message;
  }
  await new Promise((r) => setTimeout(r, 1000));
}
console.error(`TwerkOS did not answer at ${url.origin} within two minutes: ${last}`);
process.exit(1);
