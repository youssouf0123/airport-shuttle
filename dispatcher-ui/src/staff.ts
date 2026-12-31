import { positions, Position } from './staff-positions';
import { DirectoryPages } from './directory-pages';
import { DirectorySearch } from './directory-search';
import { Component, inject, OnInit } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { IonIcon } from '@ionic/angular/standalone';
import { addIcons } from 'ionicons';
import { trashOutline, warningOutline } from 'ionicons/icons';
addIcons({trashOutline,warningOutline});
import { Api } from './api';
import { I18n, TranslatePipe } from './i18n';

interface Member {
  id?:number;
  firstName:string;
  lastName:string;
  position:Position|'';
  title:string|null;
  email:string|null;
  phone:string|null;
  active:boolean;
  hasLogin?:boolean;
  password?:string;
}
interface Directory { members:Member[]; page:number; total:number }
const blank = ():Member => ({
  firstName:'',lastName:'',position:'',title:'',phone:'',email:'',active:true,password:''
});

@Component({
  selector:'staff-directory', standalone:true,
  imports:[CommonModule,FormsModule,TranslatePipe,IonIcon,DirectorySearch,DirectoryPages],
  templateUrl:'./staff.html',
  styles:[`
    :host{display:block}
    .fleet-record-main{overflow-wrap:anywhere}
    .fleet-record-main small{display:block;margin-top:4px}
    .fleet-record .block-action {
      width:auto;
      min-height:34px;
      border-radius:6px;
      font-weight:600;
      white-space:nowrap;
      text-align:center;
    }
    @media(max-width:480px){
      .fleet-record{flex-wrap:wrap;gap:8px}
      .fleet-record-main{flex:1 1 calc(100% - 44px)}
      .fleet-record .block-action{margin-left:42px}
    }
    fieldset{padding:0;border:0;margin:0;min-width:0}
    [role=alert]{color:var(--ion-color-danger)}
  `]
})
export class StaffDirectory implements OnInit {
  private api=inject(Api);
  private i18n=inject(I18n);
  get fr(){return this.i18n.language()==='fr'}
  choices=Object.keys(positions) as Position[];
  label(key:Position|''){return key ? positions[key][this.fr?1:0] : ''}
  form=blank();
  directory:Directory={members:[],total:0,page:0};
  count?:number;
  size=5;
  applied='';
  loading=false;
  saving=false;
  error='';
  message='';
  private sequence=0;
  pendingAction: {member:Member; action:'status'|'delete'}|null=null;

  async confirmAction(){
    const target=this.pendingAction;
    if(!target || !target.member.id || this.saving)return;
    this.saving=true;
    this.error='';
    this.message='';
    try{
      const path='/staff/'+target.member.id;
      if(target.action==='delete'){
        await this.api.request(path,'DELETE');
        this.message=this.fr?'Membre supprimé.':'Staff member removed.';
      }else{
        await this.api.request(path+'/status','PUT',{active:!target.member.active});
        this.message=target.member.active
          ? (this.fr?'Membre bloqué.':'Staff member blocked.')
          : (this.fr?'Membre débloqué.':'Staff member unblocked.');
      }
      if(this.form.id===target.member.id)this.form=blank();
      this.pendingAction=null;
      await this.load(this.directory.page);
    }catch(e){
      this.pendingAction=null;
      this.error=e instanceof Error?e.message:this.i18n.text('couldNotLoad');
    }finally{this.saving=false}
  }

  ngOnInit(){void this.load(0)}
  edit(member?:Member){
    this.form=member?{...member,active:!!member.active,password:''}:blank();
    this.message='';
    this.error='';
  }
  find(query:string){
    this.applied=query;
    void this.load(0);
  }
  async load(page:number){
    const seq=++this.sequence;
    this.loading=true;
    this.error='';
    const query=new URLSearchParams({search:this.applied,page:String(page),size:String(this.size)});
    try{
      const data=await this.api.request<Directory>('/staff?'+query);
      if(seq!==this.sequence)return;
      this.directory=data;
      if(!this.applied)this.count=data.total;
    }catch(e){
      if(seq===this.sequence)this.error=e instanceof Error?e.message:this.i18n.text('couldNotLoad');
    }finally{if(seq===this.sequence)this.loading=false}
  }
  async save(){
    if(this.saving)return;
    this.saving=true;
    this.message='';
    this.error='';
    const {id,hasLogin,...data}=this.form;
    try{
      await this.api.request(id?'/staff/'+id:'/staff',id?'PUT':'POST',data);
      this.form=blank();
      this.message=this.fr?'Membre du personnel enregistré.':'Staff member saved.';
      if(!id)this.applied='';
      await this.load(id?this.directory.page:0);
    }catch(e){
      this.error=e instanceof Error?e.message:this.i18n.text('couldNotLoad');
    }finally{this.saving=false}
  }
}
