import {Component, Input, inject} from '@angular/core';
import {CommonModule} from '@angular/common';
import {FormsModule} from '@angular/forms';
import {Api} from './api';
import {I18n} from './i18n';

interface Report {id:number;description:string;resolvedAt:string|null;resolution:string|null}
@Component({selector:'ride-report',standalone:true,imports:[CommonModule,FormsModule],template:`
 <details class="route-editor" (toggle)="toggle($event)"><summary>{{fr?'Signaler un problème':'Report a problem'}}</summary>
 <ul *ngIf="reports.length"><li *ngFor="let report of reports">#{{report.id}} · {{report.resolvedAt?(fr?'Résolu':'Resolved'):(fr?'Ouvert':'Open')}} · {{report.description}} <strong>{{report.resolution}}</strong></li></ul>
 <form ngNativeValidate (ngSubmit)="send()"><label>{{fr?'Catégorie':'Category'}}<select name="category" [(ngModel)]="category"><option value="PICKUP">{{fr?'Prise en charge':'Pickup issue'}}</option><option value="LOST_ITEM">{{fr?'Objet perdu':'Lost item'}}</option><option value="FARE">{{fr?'Question sur le tarif':'Fare question'}}</option><option value="OTHER">{{fr?'Autre':'Other'}}</option></select></label>
 <label>{{fr?'Description':'Description'}}<textarea name="description" required maxlength="1000" [(ngModel)]="description"></textarea></label>
 <button class="primary-action" [disabled]="sending || !description.trim()">{{fr?'Envoyer au dispatch':'Send to dispatch'}}</button><span role="status">{{message}}</span></form></details>`})
export class RideReport {
 private api=inject(Api);private i18n=inject(I18n);
 get fr(){return this.i18n.language()==='fr'}
 private id=0;private requestKey=crypto.randomUUID();private open=false;
 description='';category='PICKUP';sending=false;message='';reports:Report[]=[];
 @Input() set tripId(value:number){
   this.id=value;this.description='';this.category='PICKUP';this.reports=[];this.message='';this.requestKey=crypto.randomUUID();
   if(this.open)void this.load();
 }
 toggle(event:Event){this.open=(event.target as HTMLDetailsElement).open;if(this.open)void this.load()}
 private async load(){const id=this.id;try{const rows=await this.api.request<Report[]>(`/trips/${id}/reports`);if(id===this.id)this.reports=rows}catch(e){this.api.error.set(String(e))}}
 async send(){
   if(this.sending)return;this.sending=true;const id=this.id;
   try{const report=await this.api.request<{id:number}>(`/trips/${id}/reports`,'POST',{description:this.description.trim(),category:this.category,requestKey:this.requestKey});
     if(id===this.id){this.message=(this.fr?'Signalement envoyé · #':'Report sent · #')+report.id;this.description='';this.requestKey=crypto.randomUUID();await this.load()}
   }catch(e){this.api.error.set(String(e))}finally{this.sending=false}
 }
}
