import { Api } from './api';

interface Result<T> {rows:T[];total:number;count:number;page:number}

export class FleetPage<T> {
  result:Result<T>={rows:[],total:0,count:0,page:0};
  query='';
  size=5;
  loading=false;
  error='';
  private sequence=0;

  constructor(private api:Api,private directory:'drivers'|'vehicles'|'assignments'|'active-drivers'|'active-staff',size=5){this.size=size}

  search(value:string){
    this.query=value;
    void this.load(0);
  }

  resize(size:number){
    this.size=size;
    void this.load(0);
  }

  async load(page=this.result.page){
    const seq=++this.sequence;
    this.loading=true;
    const params=new URLSearchParams({search:this.query,page:String(page),size:String(this.size)});
    try{
      const data=await this.api.request<Result<T>>('/'+this.directory+'/page?'+params);
      if(seq===this.sequence){
        this.result=data;
        this.error='';
      }
    }catch(e){
      if(seq===this.sequence)this.error=String(e);
    }finally{
      if(seq===this.sequence)this.loading=false;
    }
  }
}
