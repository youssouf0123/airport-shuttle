// Streams carry no account data. Periodic reconciliation also covers changes made
// by background jobs, missed events, and proxies that buffer streaming responses.
export function followTrips(role:string, refresh:()=>Promise<void>, healthy:()=>boolean) {
  let source:EventSource|undefined;
  let poll:number|undefined, reconnect:number|undefined;
  let failures=0, retries=0, generation=0;
  const visible=()=>!document.hidden && navigator.onLine;
  const schedule=(delay:number)=>{
    window.clearTimeout(poll);
    poll=window.setTimeout(sync,delay);
  };
  async function sync(){
    if(!visible())return;
    const current=generation;
    await refresh();
    if(current!==generation)return;
    failures=healthy()?0:Math.min(failures+1,5);
    const connected=source?.readyState===1;
    schedule(failures?Math.min(60000,3000*2**failures):connected?30000+Math.random()*3000:5000+Math.random()*1000);
  }
  function connect(){
    if(!visible()||!window.EventSource||document.documentElement.classList.contains("shuttle-native"))return;
    const base=String((globalThis as any).__AIRPORT_API_BASE__||'').replace(/\/$/,'');
    const stream=new EventSource(base+'/api/trip-updates?workspace='+encodeURIComponent(role),{withCredentials:true});
    source=stream;
    stream.onmessage=()=>{
      if(source!==stream)return;
      retries=0;
      schedule(100);
    };
    stream.onerror=()=>{
      if(source!==stream)return;
      stream.close();
      source=undefined;
      schedule(1000);
      reconnect=window.setTimeout(connect,Math.min(60000,3000*2**Math.min(retries++,5))+Math.random()*1000);
    };
  }
  function pause(){
    generation++;
    window.clearTimeout(poll);
    window.clearTimeout(reconnect);
    source?.close();
    source=undefined;
  }
  function resume(){
    pause();
    if(!visible())return;
    connect();
    schedule(0);
  }
  document.addEventListener('visibilitychange',resume);
  window.addEventListener('online',resume);
  window.addEventListener('offline',pause);
  window.addEventListener('pagehide',pause);
  window.addEventListener('pageshow',resume);
  if(visible()){connect();schedule(5000)}
  return ()=>{
    pause();
    document.removeEventListener('visibilitychange',resume);
    window.removeEventListener('online',resume);
    window.removeEventListener('offline',pause);
    window.removeEventListener('pagehide',pause);
    window.removeEventListener('pageshow',resume);
  };
}
