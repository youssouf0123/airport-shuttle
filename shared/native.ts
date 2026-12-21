// Only called by the installed apps. Each webview owns one set of lifecycle listeners.
export function prepareDevice(){
 document.documentElement.classList.add('shuttle-native');
 // Older Android WebViews lack AbortSignal.timeout. All API requests use it.
 if(typeof AbortSignal.timeout!=='function'){
  AbortSignal.timeout=(ms:number)=>{
   const c=new AbortController();
   setTimeout(()=>c.abort(new DOMException('Request timed out','TimeoutError')),ms);
   return c.signal;
  };
 }
}
export function back(){
 const dialog=document.querySelector<HTMLDialogElement>('dialog[open]');
 if(dialog){dialog.close();return true}
 const menu=document.querySelector<HTMLElement>('.menu-button[aria-expanded=true]');
 if(menu){menu.click();return true}
 return false;
}
