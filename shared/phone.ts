type Client={
 role:string;
 user():{id:number}|null;
 request<T>(path:string,method?:string,body?:unknown):Promise<T>;
 refresh():Promise<void>;
};
type Credentials={username:string;password:string};
type Vault={
 isAvailable():Promise<{isAvailable:boolean}>;
 isCredentialsSaved(opts:{server:string}):Promise<{isSaved:boolean}>;
 setCredentials(opts:Credentials&{server:string;accessControl:1;title:string}):Promise<void>;
 getSecureCredentials(opts:{server:string;title:string;reason:string}):Promise<Credentials>;
 deleteCredentials(opts:{server:string}):Promise<void>;
};
type Messaging={
 checkPermissions():Promise<{receive:string}>;
 requestPermissions():Promise<{receive:string}>;
 createChannel(options:{id:string;name:string;importance:5;sound:string}):Promise<void>;
 getToken():Promise<{token:string}>;
 deleteToken():Promise<void>;
 removeAllDeliveredNotifications():Promise<void>;
};
export class PhoneFeatures {
 readonly native:boolean;
 available=false;
 enrolled=false;
 remember=false;
 push=false;
 busy=false;
 message='';
 testSound?():Promise<void>;
 private generation=0;
 private readonly server:string;
 constructor(private api:Client,private platform:string,private vault:Vault,private messaging:Messaging,private french:()=>boolean){
  this.native=platform==='ios'||platform==='android';
  this.server='com.managetransportation.'+api.role.toLowerCase();
 }
 get fr(){return this.french()}
 get protectedLaunch(){return this.native&&(this.enrolled||localStorage.getItem(this.server+'.protected')==='1')}
 private get preference(){return this.server+'.alerts.'+this.api.user()?.id}
 private get title(){return this.fr?'Connexion biométrique':'Biometric sign-in'}
 async init(){
  if(!this.native)return;
  this.enrolled=localStorage.getItem(this.server+'.protected')==='1';
  try{
   this.available=(await this.vault.isAvailable()).isAvailable;
   this.enrolled=(await this.vault.isCredentialsSaved({server:this.server})).isSaved;
  }catch{this.available=false}
 }
 async save(email:string,password:string){
  if(!this.native)return;
  if(!this.enrolled&&!this.remember)localStorage.removeItem(this.server+'.protected');
  if(!this.remember||!this.available)return;
  this.remember=false;
  try{
   await this.vault.setCredentials({server:this.server,username:email,password,accessControl:1,title:this.title});
   this.enrolled=true;
   localStorage.setItem(this.server+'.protected','1');
  }catch{this.message=this.fr?'Biométrie non activée.':'Biometric sign-in was not enabled.'}
 }
 async unlock(){
  return this.vault.getSecureCredentials({server:this.server,title:this.title,reason:this.title});
 }
 async forget(){
  try{
   await this.vault.deleteCredentials({server:this.server});
   this.enrolled=false;this.remember=false;
   if(this.api.user())localStorage.removeItem(this.server+'.protected');
   this.message='';
  }catch{this.message=this.fr?'Suppression impossible.':'Could not remove saved sign-in.'}
 }
 async connect(){
  if(!this.native||!this.api.user())return;
  this.push=localStorage.getItem(this.preference)==='1';
  if(this.push)await this.enable(false);
 }
 async enable(prompt=true){
  if(!this.native||this.busy||!this.api.user())return;
  this.busy=true;this.message='';
  const version=++this.generation;
  try{
   const m=this.messaging;
   let permission=await m.checkPermissions();
   if(permission.receive!=='granted'&&prompt)permission=await m.requestPermissions();
   if(permission.receive!=='granted')throw Error();
   if(this.platform==='android' && this.api.role!=='DRIVER')await m.createChannel({id:'rides',name:this.fr?'Courses':'Ride updates',importance:5,sound:'default'});
   // iOS registration may finish a moment after the permission dialog.
   for(let attempt=0;attempt<4;attempt++){
    try{
     const {token}=await m.getToken();
     if(version!==this.generation||!this.api.user())return;
     await this.register(token,version);
     return;
    }catch(e){
     if(this.platform!=='ios'||attempt===3||version!==this.generation)throw e;
     await new Promise(resolve=>setTimeout(resolve,1000));
    }
   }
  }catch{
   if(version===this.generation){
    this.push=false;
    this.message=this.fr?'Notifications indisponibles. Vérifiez les autorisations et réessayez.':'Notifications unavailable. Check phone permissions and try again.';
   }
  }finally{this.busy=false}
 }
 private async register(token:string,version:number){
  const result=await this.api.request<{configured:boolean}>('/push/mobile','POST',{token,language:this.fr?'fr':'en'});
  if(version!==this.generation||!this.api.user())return;
  if(!result.configured)throw Error();
  this.push=true;localStorage.setItem(this.preference,'1');
 }
 async rotated(token:string){
  if(this.push&&this.api.user()&&!this.busy){
   try{await this.register(token,this.generation)}
   catch{this.push=false;this.message=this.fr?'Réactivez les notifications.':'Please re-enable notifications.'}
  }
 }
 async disable(){
  if(this.busy)return;
  this.busy=true;this.generation++;
  try{
   await this.api.request('/push/mobile','DELETE');
   localStorage.removeItem(this.preference);
   await this.signedOut();
  }catch{this.message=this.fr?'Impossible de désactiver les alertes.':'Could not disable notifications.'}
  finally{this.busy=false}
 }
 async signedOut(){
  if(!this.native)return;
  this.generation++;this.push=false;this.message='';
  await Promise.allSettled([this.messaging.deleteToken(),this.messaging.removeAllDeliveredNotifications()]);
 }
}
