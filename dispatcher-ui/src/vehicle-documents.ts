import { Component, inject, Input, OnChanges } from '@angular/core';
import { CommonModule } from '@angular/common';
import { Api } from './api';
import { I18n } from './i18n';

interface VehicleDocument { id:number; insurance?:boolean;expires?:string; description:string; fileName:string }

@Component({
 selector:'vehicle-documents',standalone:true,imports:[CommonModule],
 template:`
   <h3>{{fr?'Documents du véhicule':'Vehicle documents'}}</h3>
   <div *ngFor="let doc of documents">
     <span><strong>{{doc.insurance?(fr?'Assurance du véhicule':'Vehicle insurance'):doc.description}}</strong><small *ngIf="doc.expires">{{fr?'Expiration':'Expires'}} · {{doc.expires}}</small><small>{{doc.fileName}}</small></span>
     <button type="button" class="secondary-action" (click)="download(doc)">{{fr?'Télécharger':'Download'}}</button>
   </div>
   <small *ngIf="!loading && !error && !documents.length">{{fr?'Aucun document enregistré.':'No documents saved.'}}</small>
   <p role="alert" *ngIf="error">{{error}}</p>
   <button type="button" class="text-button" *ngIf="more" [disabled]="loading" (click)="load()">{{fr?'Afficher plus':'Show more'}}</button>
 `,
 styles:[`
   :host{display:block;margin:16px 0;min-width:0}
   h3{font-size:1rem;margin:0 0 8px}
   div{display:flex;align-items:center;flex-wrap:wrap;gap:10px;padding:12px 0;border-top:1px solid var(--line)}
   span{flex:1 1 150px;overflow-wrap:anywhere}
   small{display:block;margin-top:4px;opacity:.8}
   button.secondary-action{width:auto}
 `]
})
export class VehicleDocuments implements OnChanges {
 @Input({required:true}) vehicleId!:number;
 @Input() revision=0;
 private api=inject(Api);
 private i18n=inject(I18n);
 get fr(){return this.i18n.language()==='fr'}
 documents:VehicleDocument[]=[];
 more=false;
 loading=false;
 error='';
 private sequence=0;
 ngOnChanges(){
   this.documents=[];
   this.more=false;
   void this.load();
 }
 async load(){
   const seq=++this.sequence;
   this.loading=true;
   this.error='';
   try{
     const before=this.documents.at(-1)?.id||0;
     const rows=await this.api.request<VehicleDocument[]>('/vehicles/'+this.vehicleId+'/documents?before='+before);
     if(seq!==this.sequence)return;
     this.more=rows.length>10;
     this.documents.push(...rows.slice(0,10));
   }catch(e){
     if(seq===this.sequence)this.error=String(e);
   }finally{if(seq===this.sequence)this.loading=false}
 }
 async download(doc:VehicleDocument){
   this.error='';
   try{await this.api.downloadFile('/vehicles/'+this.vehicleId+'/documents/'+doc.id,doc.fileName)}
   catch(e){this.error=String(e)}
 }
}
