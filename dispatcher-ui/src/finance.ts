import { Component, inject, OnInit } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Api } from './api';
import { I18n, TranslatePipe } from './i18n';

const categories = {
  INSURANCE: ['Insurance','Assurance'], REPAIR: ['Repairs','Réparations'],
  SERVICE: ['Maintenance','Entretien'], FUEL: ['Fuel','Carburant'],
  STAFF: ['Staff pay','Salaires du personnel'], OTHER: ['Other','Autre']
};
type Category = keyof typeof categories;
interface Report {
  unmatched:number; outstanding:number; excess:number; allocationErrors:number; pendingTransactions:number;
  rides:number; fares:number; payments:number; refunds:number; payouts:number;
  usdCount:number; incomplete:number; staff:number; fleet:number; overhead:number;
  total:number; subtotal:number;
  vehicles:{id:number;label:string}[];
  expenses:{spentOn:string;category:Category;vehicleId:number|null;description:string;amount:number}[];
}

@Component({
  selector:'company-finance', standalone:true, imports:[CommonModule,FormsModule,TranslatePipe],
  templateUrl:'./finance.html', styleUrl:'./finance.css'
})
export class CompanyFinance implements OnInit {
  private api=inject(Api);
  i18n=inject(I18n);
  money=(value:number)=>this.i18n.formatCfa(value);
  get fr(){ return this.i18n.language()==='fr'; }
  today=new Date().toISOString().slice(0,10);
  from=this.today.slice(0,7)+'-01';
  to=this.today;
  applied={from:this.from,to:this.to};
  vehicle:number|null=null;
  page=0;
  size=5;
  report?:Report;
  loading=false;
  saving=false;
  message='';
  error='';
  editing=false;
  keys=(Object.keys(categories) as Category[]).filter(key=>key!=='STAFF');
  label(key:Category){ return categories[key][this.fr?1:0]; }
  draft=this.newExpense();
  private sequence=0;
  private newExpense(){
    return {date:this.today, category:'REPAIR' as Category, vehicleId:null as number|null,
      amount:null as number|null, description:'', requestId:crypto.randomUUID()};
  }
  ngOnInit(){this.search();}
  get pages(){return Math.max(1,Math.ceil((this.report?.total||0)/this.size));}
  vehicleName(id:number|null){
    return this.report?.vehicles.find(v=>v.id===id)?.label || (this.fr?'Entreprise':'Company');
  }
  cancel(){this.editing=false; this.draft=this.newExpense(); this.error="";}
  costs(r:Report){return r.payouts+r.staff+r.fleet+r.overhead;}
  preset(period:'today'|'month'|'year'){
    this.to=this.today;
    this.from=period==='today'?this.today:period==='month'?this.today.slice(0,7)+'-01':this.today.slice(0,4)+'-01-01';
    this.search();
  }
  search(){
    if(!this.from || !this.to || this.from>this.to){
      this.error=this.fr?'Vérifiez les dates.':'Check the start and end dates.';
      return;
    }
    this.applied={from:this.from,to:this.to};
    this.message='';
    void this.load(0);
  }
  async load(page:number){
    const seq=++this.sequence;
    this.loading=true;
    this.error='';
    const query=new URLSearchParams({...this.applied,page:String(page),size:String(this.size)});
    if(this.vehicle)query.set('vehicleId',String(this.vehicle));
    try{
      const data=await this.api.request<Report>('/finance?'+query);
      if(seq===this.sequence){
        this.report=data;
        this.page=page;
      }
    }catch(e){
      if(seq===this.sequence){
        this.report=undefined;
        this.error=e instanceof Error?e.message:this.i18n.text('couldNotLoad');
      }
    }finally{
      if(seq===this.sequence)this.loading=false;
    }
  }
  async save(){
    if(this.saving || !this.draft.description.trim())return;
    this.saving=true;
    this.error='';
    this.message='';
    try{
      await this.api.request('/finance/expenses','POST',this.draft);
      const date=this.draft.date;
      if(date<this.applied.from || date>this.applied.to){
        this.applied={from:date,to:date};
      }
      this.from=this.applied.from;
      this.to=this.applied.to;
      if(this.vehicle!==this.draft.vehicleId)this.vehicle=null;
      this.draft=this.newExpense();
      this.editing=false;
      this.message=this.fr?'Dépense enregistrée.':'Expense recorded.';
      await this.load(0);
    }catch(e){
      this.error=e instanceof Error?e.message:this.i18n.text('couldNotLoad');
    }finally{this.saving=false;}
  }
}
