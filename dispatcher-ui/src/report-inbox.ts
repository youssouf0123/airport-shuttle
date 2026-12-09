import {Component,inject} from '@angular/core';
import {CommonModule} from '@angular/common';
import {FormsModule} from '@angular/forms';
import {Api} from './api';
import {I18n} from './i18n';

interface CaseRow {
 id:number;tripId:number;reporter:string;reporterRole:string;category:string;description:string;version:number;
 resolvedAt:string|null;createdAt:string;resolution:string|null;assigneeId:number|null;assignee:string|null;
}
@Component({selector:'report-inbox',standalone:true,imports:[CommonModule,FormsModule],template:`
 <div class="page-heading"><h1>{{fr?'Signalements de trajet':'Ride reports'}}</h1><button class="secondary-action" (click)="load(page)">{{fr?'Actualiser':'Refresh'}}</button></div>
 <label>{{fr?'État':'Status'}}<select [(ngModel)]="resolved" (ngModelChange)="load(0)"><option [ngValue]="false">{{fr?'Ouverts':'Open'}}</option><option [ngValue]="true">{{fr?'Résolus':'Resolved'}}</option></select></label>
 <p *ngIf="!loading && !rows.length">{{fr?'Aucun signalement.':'No reports.'}}</p>
 <section *ngFor="let row of rows" class="earnings-table"><h2>AS-{{row.tripId}} · {{category(row.category)}}</h2>
 <small>#{{row.id}} · {{row.reporter}} · {{row.createdAt|date:'short'}}</small><p>{{row.description}}</p>
 <ng-container *ngIf="!row.resolvedAt;else closed"><label>{{fr?'Responsable':'Assigned dispatcher'}}<select [(ngModel)]="row.assigneeId">
 <option [ngValue]="null">{{fr?'Non attribué':'Unassigned'}}</option><option *ngFor="let d of dispatchers" [ngValue]="d.id">{{d.name}}</option></select></label>
 <button class="secondary-action" [disabled]="busy" (click)="update(row,false)">{{fr?'Enregistrer le responsable':'Save assignment'}}</button>
 <label>{{fr?'Résolution':'Resolution'}}<textarea maxlength="500" [(ngModel)]="row.resolution"></textarea></label>
 <button class="primary-action" [disabled]="busy || !row.resolution?.trim()" (click)="update(row,true)">{{fr?'Marquer comme résolu':'Mark resolved'}}</button></ng-container>
 <ng-template #closed><strong>{{row.assignee}}</strong><p>{{row.resolution}} · {{row.resolvedAt|date:'short'}}</p></ng-template></section>
 <div class="earnings-pagination"><button [disabled]="page===0 || loading" (click)="load(page-1)">{{fr?'Précédent':'Previous'}}</button><span>{{page+1}}</span>
 <button [disabled]="!hasNext || loading" (click)="load(page+1)">{{fr?'Suivant':'Next'}}</button></div>`})
export class ReportInbox {
 private api=inject(Api);private i18n=inject(I18n);get fr(){return this.i18n.language()==='fr'}
 dispatchers:{id:number;name:string}[]=[];rows:CaseRow[]=[];page=0;resolved=false;hasNext=false;loading=true;busy=false;private sequence=0;
 constructor(){void this.init()}
 private async init(){try{this.dispatchers=await this.api.request('/reports/dispatchers')}catch(e){this.api.error.set(String(e))}await this.load(0)}
 category(code:string){return ({PICKUP:this.fr?'Prise en charge':'Pickup issue',FARE:this.fr?'Question sur le tarif':'Fare question',LOST_ITEM:this.fr?'Objet perdu':'Lost item',OTHER:this.fr?'Autre':'Other'} as Record<string,string>)[code]}
 async load(page:number){
   const seq=++this.sequence;this.loading=true;
   try{const result=await this.api.request<{content:CaseRow[];hasNext:boolean}>(`/reports?resolved=${this.resolved}&page=${page}`);
     if(seq===this.sequence){this.rows=result.content;this.page=page;this.hasNext=result.hasNext}}
   catch(e){this.api.error.set(String(e))}finally{if(seq===this.sequence)this.loading=false}
 }
 async update(row:CaseRow,close:boolean){
   if(this.busy)return;this.busy=true;
   try{await this.api.request('/reports/'+row.id,'PUT',{assigneeId:row.assigneeId,resolution:close?row.resolution:null,version:row.version});
     await this.load(close && this.rows.length===1 && !this.hasNext?Math.max(0,this.page-1):this.page)}
   catch(e){this.api.error.set(String(e))}finally{this.busy=false}
 }
}
