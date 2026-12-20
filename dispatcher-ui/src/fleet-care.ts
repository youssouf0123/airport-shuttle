import {Component,inject,OnInit} from '@angular/core';
import {CommonModule} from '@angular/common';
import {FormsModule} from '@angular/forms';
import {Api,Vehicle} from './api';
import {I18n} from './i18n';
import {DirectoryPages} from './directory-pages';

const kinds={OIL:['Oil change','Vidange'],REPAIR:['Repair','Réparation'],INSPECTION:['Inspection','Contrôle'],TIRES:['Tires','Pneus'],OTHER:['Other service','Autre entretien']};
interface Item {
 id:number;kind:string;label:string;title:string;expires:string|null;original:string|null;
 km:number;currentKm:number;performed:string;cost:number;nextDate:string|null;nextKm:number|null;latest:number;
}
@Component({selector:'fleet-care',standalone:true,imports:[CommonModule,FormsModule,DirectoryPages],
 templateUrl:'./fleet-care.html',styleUrls:['./finance.css'],styles:[`
 .summary{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:12px;margin:16px 0}
 .summary button{padding:16px;text-align:left;line-height:1.3;border-radius:14px}
 .summary b{display:block;font-size:1.6rem;margin-top:6px}
 .tabs{display:flex;gap:5px;flex-wrap:wrap;margin-bottom:18px}
 .record{display:grid;grid-template-columns:minmax(0,1fr) minmax(160px,auto);gap:14px;align-items:center;padding:17px 0;border-top:1px solid var(--line);overflow-wrap:anywhere}
 .record p{margin:4px 0}
 .tag{display:inline-block;padding:5px 10px;border-radius:9px;font-size:.82rem;font-weight:650;background:#deeee9;color:#075944}
 .warn{background:#ffedc4;color:#724006}.late{background:#ffe2df;color:#8f251d}
 .filters .tick{display:flex;align-items:center;gap:8px;min-height:42px}
 .tick input{min-height:0;width:18px;height:18px;accent-color:#08755f}
 .pick{display:block;width:100%;text-align:left;margin-top:5px}
 .actions{margin-top:12px}
 @media(max-width:680px){.summary{gap:6px}.summary button{padding:10px 7px;font-size:.8rem;overflow-wrap:anywhere}.record{grid-template-columns:1fr}.page-heading{flex-wrap:wrap;gap:10px}}
 `]})
export class FleetCare implements OnInit {
 api=inject(Api);i18n=inject(I18n);get fr(){return this.i18n.language()==='fr'}
 types=Object.keys(kinds);
 label(key:string){return kinds[key as keyof typeof kinds]?.[this.fr?1:0]||key}
 today=new Date().toISOString().slice(0,10);
 soon=new Date(Date.now()+30*86400000).toISOString().slice(0,10);
 page=0;size=5;total=0;documents=false;due=false;search='';term='';loading=false;busy=false;message='';error='';
 items:Item[]=[];editing=false;vehicleSearch='';vehicles:Vehicle[]=[];selected?:Vehicle;pickerPage=0;vehicleCount=0;
 draft=this.blank();
 blank(){return {requestId:crypto.randomUUID(),kind:'OIL',date:this.today,km:null as number|null,nextKm:null as number|null,nextDate:'',cost:0,notes:''}}
 ngOnInit(){void this.load(0)}
 async load(page:number){
  if(this.loading)return;
  this.loading=true;this.error='';
  const query=new URLSearchParams({page:String(page),size:String(this.size),search:this.term,documents:String(this.documents),due:String(this.due)});
  try{
   const data=await this.api.request<{items:Item[],total:number}>('/fleet-care?'+query);
   this.items=data.items.map(i=>({...i,original:i.expires}));this.total=data.total;this.page=page;
  }catch(e){this.error=(e as Error).message;this.items=[];this.total=0}finally{this.loading=false}
 }
 tab(documents:boolean,due=false){
  if(this.loading||this.busy)return;
  this.items=[];this.total=0;this.documents=documents;this.due=due;this.search=this.term=this.message='';void this.load(0);
 }
 async pick(page:number){
  if(this.busy)return;
  this.busy=true;
  try{
   const data=await this.api.request<{rows:Vehicle[],total:number}>('/vehicles/page?size=5&page='+page+'&search='+encodeURIComponent(this.vehicleSearch));
   this.vehicles=data.rows;this.vehicleCount=data.total;this.pickerPage=page;
  }catch(e){this.error=(e as Error).message}finally{this.busy=false}
 }
 choose(v:Vehicle){this.selected=v;this.draft.km=v.mileage??null}
 open(){this.selected=undefined;this.vehicleSearch=this.error=this.message='';this.draft=this.blank();this.editing=true;void this.pick(0)}
 async save(){
  if(!this.selected||this.busy||this.loading)return;
  this.busy=true;this.error='';
  try{
   await this.api.request('/fleet-care/services','POST',{...this.draft,vehicleId:this.selected.id,nextDate:this.draft.nextDate||null});
   this.items=[];this.editing=false;this.documents=this.due=false;this.search=this.term='';
   this.message=this.fr?'Entretien enregistré.':'Service recorded.';
   await Promise.all([this.load(0),this.api.refreshCare()]);
  }catch(e){this.error=(e as Error).message}finally{this.busy=false}
 }
 async expiry(i:Item){
  if(this.busy||this.loading)return;
  this.busy=true;this.error='';
  try{
   await this.api.request('/fleet-care/documents/'+i.kind+'/'+i.id,'PUT',{expires:i.expires||null});
   this.message=this.fr?'Date enregistrée.':'Expiration date saved.';
   await Promise.all([this.load(this.page>0&&this.items.length===1&&this.due?this.page-1:this.page),this.api.refreshCare()]);
  }catch(e){this.error=(e as Error).message}finally{this.busy=false}
 }
 state(i:Item){
  if(!this.documents&&!i.latest)return '';
  const day=this.documents?i.expires:i.nextDate;
  const distance=!this.documents&&i.nextKm!=null?i.nextKm-i.currentKm:Infinity;
  if((day&&day<this.today)||distance<=0)return 'late';
  if((day&&day<=this.soon)||distance<=500)return 'warn';
  return '';
 }
}
