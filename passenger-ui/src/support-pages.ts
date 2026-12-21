import {PhoneSettings} from './phone';
import { SafetyContacts } from './safety';
import { Component, OnInit, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { IonIcon } from '@ionic/angular/standalone';
import { addIcons } from 'ionicons';
import { settingsOutline, helpCircleOutline, callOutline, mailOutline, shieldCheckmarkOutline, cardOutline, chevronDownOutline, medicalOutline, flameOutline } from 'ionicons/icons';
import { I18n, TranslatePipe } from './i18n';
import { Api } from './api';

addIcons({ settingsOutline, helpCircleOutline, callOutline, mailOutline, shieldCheckmarkOutline, cardOutline, chevronDownOutline, medicalOutline, flameOutline });
const supportStyles = `
  :host{display:block}.support-page{max-width:940px;margin:0 auto;padding:4px 0 44px;color:var(--ink)}
  .support-heading{display:flex;align-items:center;gap:16px;margin:0 0 28px;padding-bottom:22px;border-bottom:1px solid var(--line)}
  .support-heading h1{font-size:30px;letter-spacing:-.035em;margin:0}.support-heading p,.support-card p{color:var(--muted);margin:7px 0 0;line-height:1.55}
  .support-heading-icon{display:grid;place-items:center;width:54px;height:54px;border-radius:16px;background:#e5f2ee;color:#087c66;font-size:25px}
  .support-card{background:var(--ion-background-color,#fff);border:1px solid var(--line);border-radius:12px;padding:24px;margin:0 0 18px;box-shadow:0 8px 24px #1528200a}
  .support-card h2{font-size:18px;margin:0}.support-card-title{display:flex;align-items:flex-start;gap:13px;margin-bottom:18px}.support-card-title>ion-icon{font-size:22px;color:#087c66;margin-top:1px}
  .support-card-title p{font-size:14px}.support-row{display:flex;align-items:center;justify-content:space-between;gap:16px;border-top:1px solid var(--line);padding:16px 0;font-weight:600;color:var(--ink)}
  button.support-row{width:100%;border-left:0;border-right:0;border-bottom:0;background:transparent;text-align:left}.support-switch{flex:0 0 44px;width:44px;height:25px;padding:3px;background:#aab7b2;border-radius:99px;transition:background .15s}
  .support-switch span{display:block;width:19px;height:19px;background:#fff;border-radius:50%;transition:transform .15s;box-shadow:0 1px 3px #0003}.support-switch.on{background:#087c66}.support-switch.on span{transform:translateX(19px)}
  .support-row input[type=checkbox]{flex:0 0 19px;width:19px;height:19px;accent-color:#087c66}.support-note{font-size:13px;margin:2px 0 16px!important}
  ion-button{--padding-start:18px;--padding-end:18px}
  .support-grid{display:grid;grid-template-columns:1fr 1fr;align-items:stretch;gap:18px}.support-grid .support-card{margin:0;height:100%}
  .support-action{display:flex;align-items:center;gap:14px;min-height:68px;padding:13px 12px;margin-top:10px;border:1px solid var(--line);border-radius:9px;color:var(--ink);text-decoration:none;transition:border-color .15s,background .15s,transform .15s}
  .support-action>ion-icon{font-size:21px;color:#087c66;flex:0 0 26px}.support-action strong,.support-action small{display:block}.support-action small{font-size:13px;color:var(--muted);margin-top:4px}
  .support-action:hover{border-color:#9bc9bb;background:#f4f9f7;text-decoration:none;transform:translateY(-1px)}.support-action.unavailable{opacity:.76;background:color-mix(in srgb,var(--surface) 65%,transparent)}
  .safety-card{border-top:3px solid #087c66}
  .emergency-backdrop{position:fixed;inset:0;z-index:1000;display:grid;place-items:center;padding:18px;background:#08120fb8;backdrop-filter:blur(3px)}
  .emergency-dialog{width:min(100%,500px);max-height:calc(100dvh - 36px);overflow:auto;padding:24px;border:1px solid var(--line);border-radius:16px;background:var(--ion-background-color,#fff);color:var(--ink);box-shadow:0 24px 80px #0004}
  .emergency-dialog-heading{display:flex;align-items:flex-start;gap:12px;margin-bottom:8px}.emergency-dialog-heading>div{flex:1}.emergency-dialog-heading h2{margin:0;font-size:21px}.emergency-dialog-heading p{margin:6px 0 0;color:var(--muted);font-size:14px;line-height:1.45}
  .emergency-close{display:grid;place-items:center;flex:0 0 38px;width:38px;height:38px;border:1px solid var(--line);border-radius:9px;background:transparent;color:var(--ink);font-size:24px;cursor:pointer}
  .emergency-contact{display:flex;align-items:center;gap:13px;min-height:70px;margin-top:10px;padding:12px;border:1px solid var(--line);border-radius:11px;background:var(--surface);color:var(--ink);text-decoration:none;transition:background .15s,border-color .15s}
  .emergency-contact>ion-icon:first-child{font-size:23px;color:#087c66;flex:0 0 28px}.emergency-contact-copy{flex:1}.emergency-contact-copy strong,.emergency-contact-copy small{display:block}.emergency-contact-copy small{margin-top:4px;color:var(--muted);font-size:13px}.emergency-contact .call-label{display:flex;align-items:center;gap:5px;color:#087c66;font-size:13px;font-weight:700;white-space:nowrap}.emergency-contact .call-label ion-icon{font-size:17px}
  .emergency-contact:hover,.emergency-contact:focus-visible{background:#eff8f4;border-color:#8abfae;text-decoration:none;outline:none}.emergency-disclaimer{margin:14px 0 0;color:var(--muted);font-size:12px;line-height:1.45}
  .emergency-trigger{width:100%;text-align:left;font:inherit;cursor:pointer;background:transparent}.emergency-trigger:hover{background:#f4f9f7}
  :host-context(.dark-mode) .emergency-dialog{background:#182523;border-color:var(--line)}:host-context(.dark-mode) .emergency-contact{background:#202e2b}:host-context(.dark-mode) .emergency-contact:hover,:host-context(.dark-mode) .emergency-contact:focus-visible,:host-context(.dark-mode) .emergency-trigger:hover{background:#263c36;border-color:#54766c}:host-context(.dark-mode) .emergency-contact>ion-icon:first-child,:host-context(.dark-mode) .emergency-contact .call-label{color:#83d7c0}
  @media(max-width:480px){.emergency-dialog{padding:18px;border-radius:14px}.emergency-contact{gap:9px;padding:10px}.emergency-contact .call-label{font-size:12px}}
  .payment-accordion{overflow:hidden}.payment-accordion summary{display:flex;align-items:center;gap:13px;min-height:72px;cursor:pointer;list-style:none}.payment-accordion summary::-webkit-details-marker{display:none}
  .payment-summary-icon{display:grid;place-items:center;flex:0 0 42px;height:42px;border-radius:12px;background:#e5f2ee;color:#087c66;font-size:21px}
  .payment-summary-copy{display:grid;gap:4px;min-width:0}.payment-summary-copy strong{font-size:16px}.payment-summary-copy small{color:var(--muted);font-size:13px}.payment-chevron{margin-left:auto;color:var(--muted);transition:transform .15s}
  .payment-accordion[open] .payment-chevron{transform:rotate(180deg)}.payment-content{padding:18px 0 0;border-top:1px solid var(--line)}
  .payment-methods{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:10px;margin:4px 0 20px}
  .payment-method{position:relative;display:flex;align-items:center;gap:9px;min-height:56px;padding:12px;border:1px solid var(--line);border-radius:9px;background:var(--ion-background-color);color:var(--ink);font-size:14px;font-weight:600;cursor:pointer}
  .payment-method:has(input:checked){border-color:#087c66;box-shadow:inset 0 0 0 1px #087c66;background:#f1f8f5}.payment-method input{width:17px;height:17px;flex:0 0 17px;accent-color:#087c66}
  .payment-wallet-number{display:block;max-width:440px;font-size:14px;font-weight:600;color:var(--ink)}.payment-wallet-number input{display:block;margin-top:7px}
  .payment-note{max-width:650px;margin:12px 0 17px!important;font-size:13px;color:var(--muted)}.payment-save{margin-bottom:5px}
  :host-context(.dark-mode) .payment-summary-icon{background:#223b35;color:#83d7c0}
  :host-context(.dark-mode) .payment-method:has(input:checked){background:#203a33;border-color:#83d7c0;box-shadow:inset 0 0 0 1px #83d7c0}
  :host-context(.dark-mode) .support-heading-icon{background:#223b35;color:#83d7c0}
  :host-context(.dark-mode) .support-card{background:var(--ion-background-color,#182523);border-color:var(--line);box-shadow:none}
  :host-context(.dark-mode) .support-card-title>ion-icon,:host-context(.dark-mode) .support-action>ion-icon{color:#83d7c0}
  :host-context(.dark-mode) .support-action{color:var(--ink)}
  :host-context(.dark-mode) .support-action:hover{background:#20322e;border-color:#54766c}
  @media(max-width:700px){.support-grid{grid-template-columns:1fr}.support-page{padding-top:2px}.support-heading{margin-bottom:20px}.support-heading h1{font-size:27px}.support-card{padding:20px}.payment-methods{grid-template-columns:1fr}}
  @media(max-width:420px){.support-card{padding:17px}.support-heading-icon{width:48px;height:48px;border-radius:13px}}
`;

@Component({
  standalone: true,
  imports: [PhoneSettings,SafetyContacts,CommonModule, FormsModule, IonIcon, TranslatePipe],
  styles: [supportStyles],
  template: `
    <section class="support-page">
      <header class="support-heading"><span class="support-heading-icon"><ion-icon name="settings-outline" /></span><div><h1>{{'settings'|tr}}</h1><p>{{'settingsIntro'|tr}}</p></div></header>
      <article class="support-card settings-placeholder" *ngIf="api.role!=='PASSENGER'">
        <div class="support-card-title"><ion-icon name="settings-outline"/><div><h2>{{'settingsComingSoon'|tr}}</h2><p>{{'settingsIntro'|tr}}</p></div></div>
      </article>
      <details class="support-card payment-accordion" *ngIf="api.role==='PASSENGER'" [attr.aria-busy]="loading()">
        <summary><span class="payment-summary-icon"><ion-icon name="card-outline"/></span><span class="payment-summary-copy"><strong>{{'paymentPreference'|tr}}</strong><small>{{provider ? providerLabel(provider) : ('choosePaymentPreference'|tr)}}</small></span><ion-icon class="payment-chevron" name="chevron-down-outline"/></summary>
        <div class="payment-content">
          <p>{{'paymentPreferenceIntro'|tr}}</p>
          <div class="payment-methods" role="radiogroup" [attr.aria-label]="'paymentPreference'|tr">
            <label class="payment-method"><input type="radio" name="paymentProvider" value="ORANGE_MONEY" [ngModel]="provider" (ngModelChange)="selectProvider($event)" [disabled]="loading()"><span>Orange Money</span></label>
            <label class="payment-method"><input type="radio" name="paymentProvider" value="WAVE" [ngModel]="provider" (ngModelChange)="selectProvider($event)" [disabled]="loading()"><span>Wave</span></label>
            <label class="payment-method"><input type="radio" name="paymentProvider" value="MOOV_MONEY" [ngModel]="provider" (ngModelChange)="selectProvider($event)" [disabled]="loading()"><span>Moov Money</span></label>
          </div>
          <label class="payment-wallet-number">{{'mobileMoneyNumber'|tr}} <span class="optional">{{'optional'|tr}}</span><input type="tel" name="walletPhone" [(ngModel)]="walletPhone" maxlength="30" autocomplete="tel" [placeholder]="'mobileMoneyNumberPlaceholder'|tr"></label>
          <p class="payment-note">{{'paymentPreferenceNotice'|tr}}</p>
          <ion-button class="payment-save" (click)="savePreference()" [disabled]="loading() || api.busy() || !provider">{{'savePaymentPreference'|tr}}</ion-button>
        </div>
      </details>
      <phone-settings/>
      <safety-contacts/>
    </section>`
})
export class SettingsPage implements OnInit {
  api=inject(Api);i18n=inject(I18n);loading=signal(true);provider='';walletPhone='';walletPhones:Record<string,string>={ORANGE_MONEY:'',WAVE:'',MOOV_MONEY:''};
  async ngOnInit(){if(this.api.role!=='PASSENGER'){this.loading.set(false);return}try{const value=await this.api.request<{provider:string;orangePhone?:string;wavePhone?:string;moovPhone?:string}>('/payment/preference');this.provider=value.provider||'';this.walletPhones={ORANGE_MONEY:value.orangePhone||'',WAVE:value.wavePhone||'',MOOV_MONEY:value.moovPhone||''};this.walletPhone=this.provider?this.walletPhones[this.provider]||'':''}catch(e){this.api.error.set(e instanceof Error?e.message:this.i18n.text('couldNotLoad'))}finally{this.loading.set(false)}}
  selectProvider(provider:string){if(this.provider)this.walletPhones[this.provider]=this.walletPhone;this.provider=provider;this.walletPhone=this.walletPhones[provider]||''}
  providerLabel(value:string){const keys:Record<string,string>={ORANGE_MONEY:'orangeMoney',WAVE:'wave',MOOV_MONEY:'moovMoney'};return this.i18n.text(keys[value]||'choosePaymentPreference')}
  async savePreference(){const phone=this.walletPhone.trim();this.walletPhones[this.provider]=phone;await this.api.act(async()=>{const saved=await this.api.request<{provider:string;orangePhone?:string;wavePhone?:string;moovPhone?:string}>('/payment/preference','PUT',{provider:this.provider,phone});this.walletPhones={ORANGE_MONEY:saved.orangePhone||'',WAVE:saved.wavePhone||'',MOOV_MONEY:saved.moovPhone||''}},this.i18n.text('paymentPreferenceSaved'))}
}

@Component({
  standalone: true,
  imports: [CommonModule, IonIcon, TranslatePipe],
  styles: [supportStyles],
  template: `
    <section class="support-page">
      <header class="support-heading"><span class="support-heading-icon"><ion-icon name="help-circle-outline" /></span><div><h1>{{'help'|tr}}</h1><p>{{'helpIntro'|tr}}</p></div></header>
      <section class="support-grid"><article class="support-card">
        <h2>{{'rideSupport'|tr}}</h2><p>{{'rideSupportIntro'|tr}}</p>
        <a class="support-action" *ngIf="supportEmail; else noEmail" [href]="'mailto:'+supportEmail"><ion-icon name="mail-outline"/><span><strong>{{'emailSupport'|tr}}</strong><small>{{'reportProblemHelp'|tr}}</small></span></a>
        <ng-template #noEmail><div class="support-action unavailable"><ion-icon name="mail-outline"/><span><strong>{{'emailSupport'|tr}}</strong><small>{{'contactNotConfigured'|tr}}</small></span></div></ng-template>
        <a class="support-action" href="tel:+22376224531"><ion-icon name="call-outline"/><span><strong>{{'callDispatcher'|tr}}</strong><small>+223 76 22 45 31</small></span></a>
      </article>
      <article class="support-card safety-card"><div class="support-card-title"><ion-icon name="shield-checkmark-outline"/><div><h2>{{'safety'|tr}}</h2><p>{{'safetyIntro'|tr}}</p></div></div>
        <button class="support-action emergency-trigger" type="button" (click)="emergencyDialogOpen=true"><ion-icon name="call-outline"/><span><strong>{{'callEmergencyServices'|tr}}</strong><small>{{'emergencyMaliNumbers'|tr}}</small></span></button>
      </article></section>
      <div class="emergency-backdrop" *ngIf="emergencyDialogOpen" (click)="emergencyDialogOpen=false">
        <section class="emergency-dialog" role="dialog" aria-modal="true" aria-labelledby="emergency-dialog-title" (click)="$event.stopPropagation()">
          <header class="emergency-dialog-heading"><div><h2 id="emergency-dialog-title">{{'emergencyMaliTitle'|tr}}</h2><p>{{'emergencyMaliPrompt'|tr}}</p></div><button class="emergency-close" type="button" [attr.aria-label]="'closeDialog'|tr" (click)="emergencyDialogOpen=false">×</button></header>
          <a class="emergency-contact" href="tel:17"><ion-icon name="shield-checkmark-outline"/><span class="emergency-contact-copy"><strong>{{'policeEmergency'|tr}}</strong><small>17</small></span><span class="call-label">{{'tapToCall'|tr}}<ion-icon name="call-outline"/></span></a>
          <a class="emergency-contact" href="tel:15"><ion-icon name="medical-outline"/><span class="emergency-contact-copy"><strong>{{'medicalEmergency'|tr}}</strong><small>15</small></span><span class="call-label">{{'tapToCall'|tr}}<ion-icon name="call-outline"/></span></a>
          <a class="emergency-contact" href="tel:18"><ion-icon name="flame-outline"/><span class="emergency-contact-copy"><strong>{{'fireEmergency'|tr}}</strong><small>18</small></span><span class="call-label">{{'tapToCall'|tr}}<ion-icon name="call-outline"/></span></a>
          <p class="emergency-disclaimer">{{'emergencyCapacityNote'|tr}}</p>
        </section>
      </div>
    </section>`
})
export class HelpPage {
  private config = globalThis as any;
  supportEmail = String(this.config.__AIRPORT_SUPPORT_EMAIL__ || '').trim();
  dispatchPhone = '+22376224531';
  emergencyDialogOpen = false;
}
