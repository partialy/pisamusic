/** Document identity, not the page-supplied URL, defines the validity of a request. */
export class ActionDocumentSession {
  private controller=new AbortController();
  private committed=false;

  startNavigation(){
    this.committed=false;
    this.controller.abort();
    this.controller=new AbortController();
  }

  commit(){this.committed=true;}
  destroy(){this.committed=false;this.controller.abort();}

  capture(): {signal:AbortSignal;valid:()=>boolean}|null {
    if(!this.committed||this.controller.signal.aborted)return null;
    const signal=this.controller.signal;
    return {signal,valid:()=>this.committed&&!signal.aborted&&this.controller.signal===signal};
  }
}

/** Preload consumes a genuine input event only once, even while transient activation remains active. */
export class ActionGestureGate {
  private lastInput:number|null=null;
  mark(now:number){this.lastInput=now;}
  clear(){this.lastInput=null;}
  consume(now:number,active:boolean){
    const input=this.lastInput;
    this.clear();
    return active&&input!==null&&now>=input&&now-input<=1800;
  }
}
