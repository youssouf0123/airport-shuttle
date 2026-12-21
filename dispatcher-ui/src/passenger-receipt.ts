import { Component, Input, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { IonIcon } from '@ionic/angular/standalone';
import { addIcons } from 'ionicons';
import { airplaneOutline, closeOutline, downloadOutline, receiptOutline } from 'ionicons/icons';
import { Api, Trip } from './api';
import { I18n, TranslatePipe, MoneyPipe } from './i18n';

addIcons({airplaneOutline, closeOutline, downloadOutline, receiptOutline});

@Component({
 selector:'passenger-receipt', standalone:true,
 imports:[CommonModule, IonIcon, TranslatePipe, MoneyPipe],
 templateUrl:'./passenger-receipt.html', styleUrls:['./passenger-receipt.css']
})
export class PassengerReceipt {
 @Input({required:true}) trip!:Trip;
 private api=inject(Api);
 i18n=inject(I18n);
 receipt?:Trip;
 entries:{kind:string;status:string;amountXof:number}[]=[];
 downloading=false;
 error='';
 private sequence=0;
 get fr(){return this.i18n.language()==='fr'}

 async open(dialog:HTMLDialogElement){
  const seq=++this.sequence;
  const id=this.trip.id;
  this.receipt=undefined;
  this.entries=[];
  this.error='';
  dialog.showModal();
  try{
   const [trip,entries]=await Promise.all([
    this.api.request<Trip>('/trips/'+id),
    this.api.request<typeof this.entries>('/trips/'+id+'/transactions')
   ]);
   if(seq!==this.sequence||!dialog.open)return;
   this.receipt=trip;
   this.entries=entries;
  }catch(e){
   if(seq===this.sequence)this.error=e instanceof Error?e.message:this.i18n.text('couldNotLoad');
  }
 }

 async download(trip:Trip){
  if(this.downloading)return;
  const seq=this.sequence;
  this.downloading=true;
  this.error='';
  try{
   await this.api.downloadFile('/trips/'+trip.id+'/receipt?language='+this.i18n.language(),'airport-shuttle-'+trip.id+'-receipt.pdf');
  }catch(e){
   if(seq===this.sequence)this.error=e instanceof Error?e.message:this.i18n.text('couldNotLoad');
  }finally{this.downloading=false}
 }
 fareCalculation(trip:Trip){const distance=new Intl.NumberFormat(this.i18n.language()==='fr'?'fr-FR':'en-US',{minimumFractionDigits:1,maximumFractionDigits:2}).format(trip.distanceKm||0);return `${distance} km × USD ${(trip.fareRateCentsPerKm/100).toFixed(2)}/km${trip.fareDiscountPercent?' × '+(100-trip.fareDiscountPercent)+'%':''} = USD ${(trip.fareCents/100).toFixed(2)}`}
}
