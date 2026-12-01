import assert from 'node:assert/strict';
import {test} from 'node:test';
import {normalizeActionOrigin,normalizeTrustedActionOrigins,isTrustedActionDocument} from '../../yixi/src/action/trustedOrigins.ts';
test('only canonical https origins',()=>{
  assert.equal(normalizeActionOrigin('https://EXAMPLE.com:443/'),'https://example.com');
  assert.equal(normalizeActionOrigin('https://example.com:8443'),'https://example.com:8443');
  for(const x of ['http://example.com','https://*.example.com','https://example.com/path','https://user@example.com','https://example.com?x=1','https://example.com#x','https://example.com.evil/../','https://127.0.0.1','https://0x7f000001','https://foo..example.com','https://-a.example.com',' https://example.com','https://example.com:65536'])assert.throws(()=>normalizeActionOrigin(x),x);
  assert.deepEqual(normalizeTrustedActionOrigins(['https://b.example.com','https://a.example.com','https://a.example.com/']),['https://a.example.com','https://b.example.com']);
});
test('trusted origin comparison and revocation',()=>{
  assert.equal(isTrustedActionDocument('https://pisamusic.partialy.cn/h5/a'),true);
  assert.equal(isTrustedActionDocument('https://pisamusic.partialy.cn.evil.com/h5/a'),false);
  assert.equal(isTrustedActionDocument('https://pisamusic.partialy.cn:8443/h5/a'),false);
  assert.equal(isTrustedActionDocument('https://user@pisamusic.partialy.cn/h5/a'),false);
  assert.equal(isTrustedActionDocument('https://external.example.com/h5/a',['https://external.example.com']),true);
  assert.equal(isTrustedActionDocument('https://external.example.com/h5/a',[]),false);
  assert.equal(isTrustedActionDocument('https://external.example.com/h5/a',['https://external.example.com','bad']),false);
});
