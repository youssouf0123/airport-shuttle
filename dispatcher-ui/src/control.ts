import {Component,inject,OnInit} from '@angular/core';
import {CommonModule} from '@angular/common';
import {FormsModule} from '@angular/forms';
import {Api} from './api';
import {I18n} from './i18n';

interface Account {id:number; name:string; email:string; access:string; selected:string}
interface Entry {id:number; occurredAt:string; actorId:number; name:string; actorRole:string; action:string; target:string; result:number}

@Component({selector:'dispatch-control',standalone:true,imports:[CommonModule,FormsModule],styleUrls:['./finance.css'],
 styles:[`
 section{margin:16px 0}
 .row{display:flex;align-items:center;flex-wrap:wrap;gap:12px;border-top:1px solid var(--line);padding:14px 0;overflow-wrap:anywhere}
 .identity{flex:1 1 220px;min-width:0}
 small{display:block;margin:5px 0;color:var(--muted)}
 select{max-width:100%;width:auto}
 button,select{border-radius:10px;padding:10px 14px;min-height:44px}
 button{background:#066651;color:white;font-weight:600}
 button:disabled{opacity:.5}
 .log{display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1.5fr) auto}
 @media(max-width:600px){.log{grid-template-columns:1fr}.identity{flex-basis:100%}}
 `], template:`
 <h1>{{fr?'Accès et journal':'Access and activity'}}</h1>
 <p *ngIf="error" role="alert">{{error}}</p>
 <section>
  <h2>{{fr?'Comptes de répartition':'Dispatcher accounts'}}</h2>
  <p>{{fr?'Les répartiteurs gèrent les courses. Les responsables gèrent aussi le personnel, la flotte et les finances. Seuls les administrateurs gèrent les accès et consultent le journal.':'Dispatchers manage rides. Managers also manage people, vehicles and finances. Only administrators can change access and view this log.'}}</p>
  <div class="row" *ngFor="let a of accounts.slice(0,10)">
   <div class="identity"><strong>{{a.name}}</strong><small>{{a.email}}</small></div>
   <select [attr.aria-label]="a.name" [(ngModel)]="a.selected" [disabled]="busy||a.id===api.user()?.id">
    <option value="DISPATCHER">{{fr?'Répartiteur':'Dispatcher'}}</option>
    <option value="MANAGER">{{fr?'Responsable':'Manager'}}</option>
    <option value="ADMINISTRATOR">{{fr?'Administrateur':'Administrator'}}</option>
   </select>
   <button *ngIf="a.id!==api.user()?.id" [disabled]="busy||a.selected===a.access" (click)="save(a)">{{fr?'Enregistrer':'Save'}}</button>
  </div>
  <div class="actions" *ngIf="page||accounts.length>10">
   <button [disabled]="busy||page===0" (click)="load(page-1,before)">{{fr?'Précédent':'Previous'}}</button>
   <button [disabled]="busy||accounts.length<=10" (click)="load(page+1,before)">{{fr?'Suivant':'Next'}}</button>
  </div>
 </section>
 <section>
  <div class="actions"><h2>{{fr?'Journal des opérations':'Activity log'}}</h2>
   <button [disabled]="busy" (click)="load(page,0)">{{fr?'Actualiser':'Refresh'}}</button></div>
  <p *ngIf="!busy&&!entries.length">{{fr?'Aucune activité':'No activity recorded'}}</p>
  <div class="row log" *ngFor="let e of entries.slice(0,20)">
    <div><strong>{{e.name}} · #{{e.actorId}}</strong><small>{{e.occurredAt|date:'medium'}}</small></div>
    <div>{{e.action}}<small *ngIf="e.target!=='{}'">{{e.target}}</small></div>
    <b>{{e.result}}</b>
  </div>
  <button *ngIf="entries.length>20" [disabled]="busy" (click)="load(page,entries[19].id)">{{fr?'Plus ancien':'Older events'}}</button>
 </section>`})
export class Control implements OnInit {
 api=inject(Api); i18n=inject(I18n);
 get fr(){return this.i18n.language()==='fr'}
 accounts:Account[]=[]; entries:Entry[]=[]; page=0; before=0; busy=false; error='';
 ngOnInit(){void this.load(0,0)}
 async load(page:number,before:number){
  this.busy=true;this.error='';
  try{
   const [accounts,entries]=await Promise.all([
    this.api.request<Account[]>('/control/accounts?page='+page),
    this.api.request<Entry[]>('/control/audit?before='+before)]);
   this.accounts=accounts.map(a=>({...a,selected:a.access}));
   this.entries=entries;this.page=page;this.before=before;
  }catch(e){this.accounts=[];this.entries=[];this.error=(e as Error).message}
  finally{this.busy=false}
 }
 async save(a:Account){
  this.busy=true;
  try{
   await this.api.request('/control/accounts/'+a.id,'PUT',{access:a.selected,previous:a.access});
   await this.load(this.page,0);
  }catch(e){this.error=(e as Error).message}
  finally{this.busy=false}
 }
}
