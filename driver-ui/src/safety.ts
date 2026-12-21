import {Capacitor} from '@capacitor/core';
import {Share} from '@capacitor/share';
import {Component,inject,Input,ViewChild,ElementRef} from '@angular/core';
import {CommonModule} from '@angular/common';
import {FormsModule} from '@angular/forms';
import {Api} from './api';
import {I18n} from './i18n';
import {ContactForm,RideActions} from '../../shared/safety';

@Component({selector:'safety-contacts',standalone:true,imports:[CommonModule,FormsModule],
 templateUrl:'../../shared/contacts.html',styleUrl:'../../shared/safety.css'})
export class SafetyContacts extends ContactForm {
 private i18n=inject(I18n);
 get fr(){return this.i18n.language()==='fr'}
 constructor(){super(inject(Api))}
 ngOnInit(){void this.load()}
}
@Component({selector:'ride-actions',standalone:true,imports:[CommonModule],
 templateUrl:'../../shared/actions.html',styleUrl:'../../shared/safety.css'})
export class SafetyActions extends RideActions {
 private i18n=inject(I18n);
 native=Capacitor.isNativePlatform();
 async shareLink(){
  try{await Share.share({url:this.url,title:this.fr?'Suivre ma course':'Track my ride'})}
  catch{ /* The sheet can be dismissed without sending. */ }
 }
 passenger=inject(Api).role==='PASSENGER';
 get fr(){return this.i18n.language()==='fr'}
 constructor(){super(inject(Api))}
 @ViewChild('confirm') confirm?:ElementRef<HTMLDialogElement>;
 @ViewChild('share') share?:ElementRef<HTMLDialogElement>;
 @Input({required:true}) set tripId(value:number){
   this.confirm?.nativeElement.close();this.share?.nativeElement.close();
   this.start(value);
 }
 delivery(status:string){
   const names:Record<string,string[]>={PENDING:['Queued','En attente'],SENDING:['Sending','Envoi'],ACCEPTED:['Accepted by provider · delivery unconfirmed','Accepté par le fournisseur · livraison non confirmée'],FAILED:['Failed','Échec'],CANCELLED:['Cancelled','Annulé']};
   return (names[status]||['Delivery unknown','Livraison inconnue'])[this.fr?1:0];
 }
 ngOnDestroy(){this.stop()}
}
