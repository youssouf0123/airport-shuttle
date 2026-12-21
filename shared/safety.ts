type Client={request<T>(path:string,method?:string,body?:unknown):Promise<T>};
type Contact={name:string;phone:string;relationship:string;whatsapp:boolean};
type Settings={contacts:Contact[];autoShare:boolean;sms:boolean;whatsapp:boolean};
type Status={sharing:boolean;contacts:number;sms:boolean;incident?:{id:number;acknowledged:string|null};messages?:{channel:string;status:string;total:number}[]};
export class ContactForm {
 data?:Settings;
 busy=false;
 error='';
 saved=false;
 constructor(private client:Client){}
 async load(){
  this.error='';
  try{this.data=await this.client.request<Settings>('/safety/contacts')}
  catch(e){this.error=(e as Error).message}
 }
 async save(){
  if(!this.data||this.busy)return;
  this.busy=true;this.error='';this.saved=false;
  const contacts=this.data.contacts.map(c=>{
   const digits=c.phone.replace(/[\s().-]/g,'');
   return {...c,name:c.name.trim(),relationship:c.relationship.trim(),phone:digits.length===8&&!digits.startsWith('+')?'+223'+digits:digits};
  });
  try{
   await this.client.request('/safety/contacts','PUT',{contacts,autoShare:this.data.autoShare});
   this.data.contacts=contacts;this.saved=true;
  }catch(e){this.error=(e as Error).message}finally{this.busy=false}
 }
}
export class RideActions {
 id=0;
 info?:Status;
 url='';
 copied=false;
 busy=false;
 sending=false;
 error='';
 sosError=false;
 seconds=0;
 private countdown?:ReturnType<typeof setInterval>;
 private poll?:ReturnType<typeof setInterval>;
 private key='';
 private revision=0;
 constructor(private client:Client){}
 get path(){return '/safety/rides/'+this.id}
 get encoded(){return encodeURIComponent(this.url)}
 start(id:number){
  this.stop();this.id=id;this.info=undefined;this.url=this.error=this.key='';
  this.copied=this.sosError=this.sending=this.busy=false;
  void this.reload();
  this.poll=setInterval(()=>{if(this.info?.incident&&!document.hidden)void this.reload()},8000);
 }
 async reload(){
  const version=this.revision;
  try{
   const info=await this.client.request<Status>(this.path);
   if(version===this.revision){this.info=info;if(!info.sharing)this.url=''}
  }catch{ /* Never disable SOS when a status check fails. */ }
 }
 async link(revoke=false){
  if(this.busy)return;
  this.busy=true;this.error='';this.copied=false;
  const id=this.id;
  try{
   const result=await this.client.request<{url:string}>(this.path+'/link',revoke?'DELETE':'POST');
   if(id!==this.id)return;
   this.url=result?.url||'';this.revision++;await this.reload();
  }catch(e){if(id===this.id)this.error=(e as Error).message}
  finally{if(id===this.id)this.busy=false}
 }
 async copy(input:HTMLInputElement){
  input.select();
  try{await navigator.clipboard.writeText(this.url);this.copied=true}catch{input.focus();input.select()}
 }
 begin(dialog:HTMLDialogElement){
  if(this.sending||this.seconds)return;
  dialog.showModal();
  this.key ||= crypto.randomUUID?.() ?? 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, ch=>{
   const n=crypto.getRandomValues(new Uint8Array(1))[0]&15;
   return (ch==='x'?n:(n&3)|8).toString(16);
  });
  this.seconds=5;this.sosError=false;
  const deadline=Date.now()+5000;
  this.countdown=setInterval(()=>{
   this.seconds=Math.max(0,Math.ceil((deadline-Date.now())/1000));
   if(!this.seconds)void this.send(dialog);
  },200);
 }
 cancel(){clearInterval(this.countdown);this.seconds=0}
 async send(dialog:HTMLDialogElement){
  if(this.sending||!dialog.open)return;
  this.cancel();dialog.close();this.sending=true;
  const id=this.id;
  try{
   const info=await this.client.request<Status>(this.path+'/sos','POST',{requestId:this.key});
   if(this.id===id){this.revision++;this.info=info;this.sosError=!info.incident;this.key=''}
  }catch{if(this.id===id){this.sosError=true;await this.reload()}}
  finally{if(this.id===id)this.sending=false}
 }
 stop(){this.revision++;this.cancel();clearInterval(this.poll);this.id=0}
}
