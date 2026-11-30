import assert from 'node:assert/strict';
import {test} from 'node:test';
import {ActionDocumentSession,ActionGestureGate} from '../../yixi/src/action/hostSecurity.ts';
import {normalizeActionOrigin,isTrustedActionDocument} from '../../yixi/src/action/trustedOrigins.ts';

test('no capability before main document commit',()=>{
  const session=new ActionDocumentSession();
  assert.equal(session.capture(),null);
  session.commit();
  assert.equal(session.capture().valid(),true);
});
test('navigation and destruction invalidate prior document requests, even on the same URL',()=>{
  const session=new ActionDocumentSession();
  session.commit();
  const old=session.capture();
  session.startNavigation();
  assert.equal(old.signal.aborted,true);
  assert.equal(old.valid(),false);
  assert.equal(session.capture(),null);
  session.commit();
  const next=session.capture();
  assert.equal(next.valid(),true);
  assert.equal(old.valid(),false);
  session.destroy();
  assert.equal(next.valid(),false);
});
test('gesture is one-use, expires and is cleared on navigation',()=>{
  const gate=new ActionGestureGate();
  assert.equal(gate.consume(100,true),false);
  gate.mark(100);
  assert.equal(gate.consume(101,true),true);
  assert.equal(gate.consume(102,true),false);
  gate.mark(100);
  assert.equal(gate.consume(1901,true),false);
  gate.mark(100);
  assert.equal(gate.consume(101,false),false);
  assert.equal(gate.consume(102,true),false);
  gate.mark(100);gate.clear();
  assert.equal(gate.consume(101,true),false);
});
test('dynamic policy revocation and exact ports',()=>{
  const dynamic=['https://h5.example.com:8443'];
  assert.equal(isTrustedActionDocument('https://h5.example.com:8443/h5',dynamic),true);
  assert.equal(isTrustedActionDocument('https://h5.example.com:8443/h5',[]),false);
  assert.equal(isTrustedActionDocument('https://h5.example.com/h5',dynamic),false);
  assert.throws(()=>normalizeActionOrigin('https://h5.example.com:0'));
});

test('HTTP browsing does not grant native action trust',()=>{
  assert.equal(isTrustedActionDocument('http://localhost:5174/h5/'),false);
  assert.equal(isTrustedActionDocument('http://pisamusic.partialy.cn/h5/'),false);
  assert.throws(()=>normalizeActionOrigin('http://localhost:5174'));
});
