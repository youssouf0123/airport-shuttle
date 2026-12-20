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
 <ul><li *ngFor="let row of records">{{row.kind}} · {{i18n.formatCfa(row.amountXof)}} · {{row.provider}} · {{row.reference}} · {{row.status}}
 <button type="button" *ngIf="row.status==='PENDING'" (click)="review(row)">{{fr?'Vérifier':'Reconcile'}}</button></li></ul>
 <p>{{fr?'Enregistrez ici le résultat vérifié auprès du prestataire.':'Record the result shown on the provider or cash receipt.'}}</p>
 <form ngNativeValidate (ngSubmit)="save()">
 <label>{{fr?'Opération':'Transaction'}}<select name="kind" [disabled]="reviewing" [ngModel]="draft.kind" (ngModelChange)="changeKind($event)"><option value="PAYMENT">{{fr?'Paiement':'Payment'}}</option><option value="REFUND">{{fr?'Remboursement':'Refund'}}</option></select></label>
 <label *ngIf="draft.kind==='REFUND' && !reviewing && payments.length>1">{{fr?'Paiement à rembourser':'Payment to refund'}}<select required name="payment" [ngModel]="draft.paymentId" (ngModelChange)="choosePayment($event)">
 <option [ngValue]="null">{{fr?'Choisir un paiement':'Choose a payment'}}</option><option *ngFor="let p of payments" [ngValue]="p.id">{{p.provider}} · {{p.reference}} · {{i18n.formatCfa(p.amountXof)}}</option></select></label>
 <p *ngIf="draft.kind==='REFUND' && !reviewing && !payments.length">{{fr?'Aucun paiement confirmé pour ce trajet.':'No confirmed payment for this ride.'}}</p>
 <label>{{fr?'Mode de paiement':'Provider'}}<select name="provider" [disabled]="draft.kind==='REFUND' || reviewing" [(ngModel)]="draft.provider"><option value="ORANGE_MONEY">Orange Money</option><option value="WAVE">Wave</option><option value="MOOV_MONEY">Moov Money</option><option value="CASH">{{fr?'Espèces':'Cash'}}</option></select></label>
 <label>{{fr?'Montant':'Amount'}} (CFA)<input name="amount" [readOnly]="reviewing" type="number" min="1" step="1" required [(ngModel)]="draft.amountXof"></label>
 <label>{{fr?'Référence du reçu':'Receipt reference'}}<input name="ref" [readOnly]="draft.kind==='REFUND' || reviewing" required maxlength="100" [(ngModel)]="draft.reference"></label>
 <label>{{fr?'État du paiement':'Payment status'}}<select name="status" [(ngModel)]="draft.status"><option value="PENDING">{{fr?'En attente':'Pending'}}</option><option value="CONFIRMED">{{fr?'Confirmé sur le reçu':'Confirmed on receipt'}}</option><option value="FAILED">{{fr?'Échec':'Failed'}}</option></select></label>
 <div class="transaction-actions">
   <button class="record-transaction" type="submit" [attr.aria-busy]="saving"
     [disabled]="saving || (draft.kind==='REFUND' && !reviewing && !draft.paymentId)">
     <svg aria-hidden="true" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
       <path d="M5 3h14v18l-3.5-2-3.5 2-3.5-2L5 21zM9 7h6M9 12l2 2 4-4"/>
     </svg>
     {{saving ? (fr?'Enregistrement…':'Recording…') : (fr?'Enregistrer':'Record transaction')}}
   </button>
   <button *ngIf="reviewing" class="secondary-action" type="button" (click)="reset()">{{fr?'Annuler':'Cancel'}}</button>
 </div>
 </form></details>`,styles:[`
   .transaction-actions{display:flex;flex-wrap:wrap;gap:10px;margin:16px 0;grid-column:1/-1}
   .record-transaction{
     display:inline-flex;align-items:center;justify-content:center;gap:9px;
     min-height:46px;padding:12px 18px;border:0;border-radius:11px;
     background:#08745f;color:#fff;font-size:15px;font-weight:600;line-height:1.3;
     box-shadow:0 2px 5px #063c3226;cursor:pointer;
     transition:background-color .15s,box-shadow .15s;
   }
   .record-transaction svg{flex:none}
   .record-transaction:hover:enabled{background:#055f4e;box-shadow:0 3px 8px #063c3233}
   .record-transaction:active:enabled{background:#054c40;box-shadow:none}
   .record-transaction:focus-visible{outline:3px solid #159e82;outline-offset:3px}
   .record-transaction:disabled{opacity:.6;cursor:not-allowed;box-shadow:none}
   .record-transaction[aria-busy=true]{cursor:wait}
   :host-context(.dark-mode) .record-transaction{border:1px solid #4fb59e}
   @media(max-width:600px){.transaction-actions button{width:100%}}
 `]})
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
