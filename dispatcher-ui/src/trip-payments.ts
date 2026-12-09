import { Component, Input, Output, EventEmitter, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Api } from './api';
import { I18n } from './i18n';

interface Entry {
  id?:number; paymentId?:number|null; refundKey?:string|null; provider:string; reference:string; amountXof:number|null; kind:string; status:string;
}
const blank = ():Entry => ({provider:'ORANGE_MONEY',reference:'',amountXof:null,kind:'PAYMENT',status:'PENDING'});

@Component({selector:'trip-payments',standalone:true,imports:[CommonModule,FormsModule],template:`
 <details (toggle)="toggle($event)"><summary>{{fr?'Paiements et remboursements':'Payments and refunds'}}</summary>
 <ul><li *ngFor="let row of records">{{row.kind}} · {{row.amountXof|number}} CFA · {{row.provider}} · {{row.reference}} · {{row.status}}
 <button type="button" *ngIf="row.status==='PENDING'" (click)="review(row)">{{fr?'Vérifier':'Reconcile'}}</button></li></ul>
 <p>{{fr?'Enregistrez ici le résultat vérifié auprès du prestataire.':'Record the result shown on the provider or cash receipt.'}}</p>
 <form ngNativeValidate (ngSubmit)="save()">
 <label>{{fr?'Opération':'Transaction'}}<select name="kind" [disabled]="reviewing" [ngModel]="draft.kind" (ngModelChange)="changeKind($event)"><option value="PAYMENT">{{fr?'Paiement':'Payment'}}</option><option value="REFUND">{{fr?'Remboursement':'Refund'}}</option></select></label>
 <label *ngIf="draft.kind==='REFUND' && !reviewing && payments.length>1">{{fr?'Paiement à rembourser':'Payment to refund'}}<select required name="payment" [ngModel]="draft.paymentId" (ngModelChange)="choosePayment($event)">
 <option [ngValue]="null">{{fr?'Choisir un paiement':'Choose a payment'}}</option><option *ngFor="let p of payments" [ngValue]="p.id">{{p.provider}} · {{p.reference}} · {{p.amountXof|number}} CFA</option></select></label>
 <p *ngIf="draft.kind==='REFUND' && !reviewing && !payments.length">{{fr?'Aucun paiement confirmé pour ce trajet.':'No confirmed payment for this ride.'}}</p>
 <label>{{fr?'Mode de paiement':'Provider'}}<select name="provider" [disabled]="draft.kind==='REFUND' || reviewing" [(ngModel)]="draft.provider"><option value="ORANGE_MONEY">Orange Money</option><option value="WAVE">Wave</option><option value="MOOV_MONEY">Moov Money</option><option value="CASH">{{fr?'Espèces':'Cash'}}</option></select></label>
 <label>{{fr?'Montant':'Amount'}} (CFA)<input name="amount" [readOnly]="reviewing" type="number" min="1" step="1" required [(ngModel)]="draft.amountXof"></label>
 <label>{{fr?'Référence du reçu':'Receipt reference'}}<input name="ref" [readOnly]="draft.kind==='REFUND' || reviewing" required maxlength="100" [(ngModel)]="draft.reference"></label>
 <label>{{fr?'État du paiement':'Payment status'}}<select name="status" [(ngModel)]="draft.status"><option value="PENDING">{{fr?'En attente':'Pending'}}</option><option value="CONFIRMED">{{fr?'Confirmé sur le reçu':'Confirmed on receipt'}}</option><option value="FAILED">{{fr?'Échec':'Failed'}}</option></select></label>
 <button type="submit" [disabled]="saving || (draft.kind==='REFUND' && !reviewing && !draft.paymentId)">{{fr?'Enregistrer':'Record transaction'}}</button><button *ngIf="reviewing" type="button" (click)="reset()">{{fr?'Annuler':'Cancel'}}</button></form></details>`})
export class TripPayments {
  api=inject(Api); i18n=inject(I18n); records:Entry[]=[]; draft=blank(); open=false; saving=false;
  @Output() recorded=new EventEmitter<void>();
  private id=0;
  reviewing=false;
  get payments(){return this.records.filter(p=>p.kind==='PAYMENT' && p.status==='CONFIRMED')}
  reset(){this.reviewing=false;this.draft=blank()}
  changeKind(kind:string){
    this.reset();this.draft.kind=kind;
    if(kind==='REFUND')this.choosePayment(this.payments.length===1?this.payments[0].id:null);
  }
  choosePayment(id?:number|null){
    const payment=this.payments.find(p=>p.id===id);
    this.draft={...this.draft,paymentId:payment?.id??null,provider:payment?.provider??'',reference:payment?.reference??'',refundKey:crypto.randomUUID(),amountXof:null};
  }
  get fr(){return this.i18n.language()==='fr'}
  @Input() set tripId(id:number){this.id=id;this.records=[];this.reset();if(this.open)void this.load()}
  toggle(event:Event){this.open=(event.target as HTMLDetailsElement).open;if(this.open)void this.load()}
  review(row:Entry){this.reviewing=true;this.draft={...row,status:'CONFIRMED'}}
  async load(){const id=this.id;try{const rows=await this.api.request<Entry[]>(`/trips/${id}/transactions`);if(this.id===id){this.records=rows;if(this.draft.kind==='REFUND'&&!this.reviewing&&!this.draft.paymentId&&this.payments.length===1)this.choosePayment(this.payments[0].id)}}
    catch(e){this.api.error.set(String(e))}}
  async save(){if(this.saving)return;this.saving=true;const id=this.id;
    try{await this.api.request(`/trips/${id}/transactions`,'POST',this.draft);if(id===this.id){this.reset();this.recorded.emit();await this.load()}}
    catch(e){this.api.error.set(String(e))}finally{this.saving=false}}
}
