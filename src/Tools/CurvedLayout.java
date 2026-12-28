package Tools;

import arc.struct.Seq;
import mindustry.entities.units.BuildPlan;
import mindustry.world.Tile;
import mindustry.world.blocks.distribution.Duct;
import mindustry.world.blocks.power.BeamNode;
import mindustry.world.blocks.production.WallCrafter;
import mindustry.world.blocks.production.BeamDrill;
import java.util.*;
import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;

/** 在选区内分别建立指向出口的管道树、共用同一电网的激光树。 */
final class CurvedLayout {
    private static final int[] dx={1,0,-1,0}, dy={0,1,0,-1};
    private record Site(int p,int rotation,float rate){}
    private final int w,h,n,exit,range;
    private final boolean[] pipe,node,opaque,occupied;
    private final int[] parent,queue,beam,feed,neighbors;
    private final List<Site> sites=new ArrayList<>();
    private final Seq<BuildPlan> best=new Seq<>();
    private float score;
    private boolean refining;
    private record Attempt(List<Site> group,int trial,int axis){}
    private final Set<Attempt> attempts=new HashSet<>();
    private boolean contour;
    private int preferred, minimum, layoutCost;
    private int bestDistance=Integer.MAX_VALUE;
    private List<Site> winning;
    private int winningTrial;
    boolean bore,gas;
    final boolean[] liquid,ray;
    final int[] lengths;

    CurvedLayout(int w,int h,int exit,int range){
        this.w=w;this.h=h;this.exit=exit;this.range=range;n=w*h;
        pipe=new boolean[n];node=new boolean[n];opaque=new boolean[n];occupied=new boolean[n];
        parent=new int[n];queue=new int[n];beam=new int[n];feed=new int[n];
        neighbors=new int[4*n];
        for(int p=0;p<n;p++) for(int r=0;r<4;r++){
            int x=p%w+dx[r],y=p/w+dy[r];
            neighbors[4*p+r]=x<0||x>=w||y<0||y>=h?-1:x+y*w;
        }
        liquid=new boolean[n];ray=new boolean[n];lengths=new int[n*8];
    }

    static boolean generate(Seq<BuildPlan> plans,int x,int y,int tx,int ty,int limit,boolean bore,boolean gas){
        int left=Math.min(x,tx), bottom=Math.min(y,ty);
        int w=Math.abs(tx-x)+2,h=Math.abs(ty-y)+2;
        if((long)w*h>limit*6L) return false;
        int end=(tx>=x?w-1:0)+(ty>=y?h-1:0)*w;
        CurvedLayout map=new CurvedLayout(w,h,end,((BeamNode)beamNode).range);
        WallCrafter mill=(WallCrafter)cliffCrusher;
        BeamDrill drill=(BeamDrill)plasmaBore;
        map.bore=bore;map.gas=gas;
        for(int p=0;p<map.n;p++){
            int a=left+p%w,b=bottom+p/w;
            Tile t=world.tile(a,b);
            if(t==null || t.build!=null){
                map.opaque[p]=true;
                continue;
            }
            map.pipe[p]=DrillLayout.free(a,b,duct);
            map.node[p]=DrillLayout.free(a,b,beamNode);
            if(gas) map.liquid[p]=DrillLayout.free(a,b,reinforcedConduit) && DrillLayout.free(a,b,reinforcedLiquidRouter);
            if(p%w==w-1 || p/w==h-1) continue;
            for(int r=0;r<4;r++){
                float rate=0;
                for(int j=0;j<2;j++){
                    int sx=a+(r==0?2:r==2?-1:j),sy=b+(r==1?2:r==3?-1:j);
                    for(int k=0;k<(bore?drill.range:1);k++){
                        Tile wall=world.tile(sx+k*dx[r],sy+k*dy[r]);
                        if(wall==null) break;
                        if(!wall.solid()) continue;
                        if(!bore) rate+=wall.block().attributes.get(mill.attribute);
                        else{
                            var item=wall.wallDrop();
                            if(item!=null && item.hardness<=drill.tier && (drill.blockedItems==null||!drill.blockedItems.contains(item))){
                                map.lengths[p*8+r*2+j]=k+1;
                                rate++;
                            }
                        }
                        break;
                    }
                }
                if(rate>0 && control.input.validPlace(a,b,bore?drill:mill,r,null,true)) map.sites.add(new Site(p,r,rate));
            }
        }
        map.solve(limit);
        map.splitOutputs(limit, (bore && !gas ? 0.9f : 1f) * 60f / ((Duct)duct).speed,
            bore ? 60f / drill.drillTime * (gas ? drill.optionalBoostIntensity : 1f) : 60f / mill.drillTime);
        for(BuildPlan plan:map.best){
            plan.x+=left; plan.y+=bottom; plan.animScale=1f;
            plans.add(plan);
        }
        return true;
    }

    // 路径树只向出口汇流，整棵树的输入上界也是任一子段的上界。
    void splitOutputs(int limit,float capacity,float perHit){
        splitOnly(limit,capacity,perHit);
        if(gas && winning!=null) infill(limit,capacity,perHit);
        if(best.any()) trunk(limit);
    }

    // 记录实际射线落点。使用世界相对坐标，选区外的墙也可能在射程内。
    private int oreKey(Site s,int i){
        int r=s.rotation,k=lengths[s.p*8+2*r+i];
        int x=s.p%w+(r==0?1:r==2?0:i)+dx[r]*k;
        int y=s.p/w+(r==1?1:r==3?0:i)+dy[r]*k;
        return (x<<16) ^ (y&65535);
    }

    private int fresh(Site s,Set<Integer> mined){
        int count=0;
        for(int i=0;i<2;i++) if(lengths[s.p*8+s.rotation*2+i]>0 && !mined.contains(oreKey(s,i))) count++;
        return count;
    }

    private boolean adjacentOutputs(){
        int direction=-1,min=n,max=-1,count=0;
        for(BuildPlan b:best) if(b.block==duct && step(b.x+w*b.y,b.rotation)<0){
            if(direction>=0 && direction!=b.rotation) return false;
            direction=b.rotation;
            int v=direction%2==0?b.y:b.x;
            min=Math.min(min,v);
            max=Math.max(max,v);
            count++;
        }
        return count>0 && max-min+1==count;
    }

    // 保留已经接通的机器，尝试在剩余空间补机。每次试排重新检查三套网络。
    private void infill(int limit,float capacity,float perHit){
        int budget=n>3000?12:36;
        List<Site> base=new ArrayList<>();
        boolean[] active=new boolean[n];
        for(BuildPlan b:best) if(b.block==plasmaBore) active[b.x+w*b.y]=true;
        for(Site s:winning) if(active[s.p]) base.add(s);
        if(base.isEmpty()) return;
        while(budget>0 && rebuild(base)){
            Set<Integer> mined=new HashSet<>();
            int hits=0;
            for(Site s:base){
                hits+=s.rate;
                for(int i=0;i<2;i++) if(lengths[s.p*8+s.rotation*2+i]>0) mined.add(oreKey(s,i));
            }
            List<Site> options=new ArrayList<>();
            for(Site s:sites){
                int p=s.p;
                if(occupied[p]||occupied[p+1]||occupied[p+w]||occupied[p+w+1]||
                   ray[p]||ray[p+1]||ray[p+w]||ray[p+w+1]||!sight(s,false)) continue;
                if(fresh(s,mined)>0) options.add(s);
            }
            options.sort(Comparator.comparingInt((Site s)->distanceCost(s)-40*fresh(s,mined)-(int)s.rate*16));
            Seq<BuildPlan> saved=best.copy();
            boolean improved=false;
            boolean aligned=adjacentOutputs();
            Seq<BuildPlan> fallback=null;
            List<Site> fallbackGroup=null;
            outer: for(Site extra:options){
                if(fallback!=null) break;
                if(budget<=0) break;
                List<Site> group=new ArrayList<>(base);
                group.add(extra);
                if(!rebuild(group)) continue;
                for(int trial:new int[]{17,2,27,1}){
                    if(budget--<=0) break outer;
                    score=hits+extra.rate;
                    bestDistance=Integer.MAX_VALUE;
                    best.clear();
                    route(new ArrayList<>(group),trial,limit);
                    if(best.isEmpty()) continue;
                    splitOnly(limit,capacity,perHit);
                    if(best.count(b->b.block==plasmaBore)!=group.size()) continue;
                    if(aligned && !adjacentOutputs()){
                        if(fallback==null){
                            fallback=best.copy();
                            fallbackGroup=group;
                        }
                        continue;
                    }
                    base=group;
                    improved=true;
                    break outer;
                }
            }
            if(!improved){
                best.clear();
                if(fallback!=null){
                    best.addAll(fallback);
                    base=fallbackGroup;
                    continue;
                }
                best.addAll(saved);
                break;
            }
        }
        winning=base;
    }

    // 从最后一个进料或汇流点往后重排。保留每台机器接触的全部管道。
    private void trunk(int limit){
        if(best.count(b->b.block==duct && step(b.x+w*b.y,b.rotation)<0)<2) return;
        BuildPlan[] grid=new BuildPlan[n];
        int[] incoming=new int[n];
        boolean[] free=pipe.clone();
        List<Integer> roots=new ArrayList<>();
        for(BuildPlan b:best){
            int p=b.x+w*b.y;
            grid[p]=b;
            if(b.block==duct){
                int q=step(p,b.rotation);
                if(q<0) roots.add(p);
                else incoming[q]++;
            }else{
                b.block.iterateTaken(b.x,b.y,(x,y)->free[x+w*y]=false);
                if(b.block==plasmaBore || b.block==cliffCrusher) for(int i=0;i<8;i++){
                    int q=edge(p,i);
                    if(q>=0) free[q]=false;
                }
            }
        }
        // 紧贴机器、直接向框外输出的短支路不强行穿越整个采矿区。
        roots.removeIf(p->p!=exit && !free[p] && Math.abs(p%w-exit%w)+Math.abs(p/w-exit/w)>roots.size());
        int lanes=roots.size();
        if(lanes<2) return;
        boolean[] tail=new boolean[n];
        List<Integer> taps=new ArrayList<>();
        for(int p:roots){
            while(incoming[p]==1 && free[p]){
                int prev=-1;
                for(int d=0;d<4;d++){
                    int q=step(p,d);
                    if(q>=0 && grid[q]!=null && grid[q].block==duct && step(q,grid[q].rotation)==p) prev=q;
                }
                if(prev<0) return;
                tail[p]=true;
                p=prev;
            }
            taps.add(p);
        }
        Seq<BuildPlan> fixed=new Seq<>();
        int oldLength=0;
        for(BuildPlan b:best){
            int p=b.x+w*b.y;
            if(tail[p]){oldLength++;continue;}
            free[p]=false;
            if(b.block!=duct || !taps.contains(p)) fixed.add(b);
        }
        Seq<BuildPlan> original=new Seq<>();
        for(BuildPlan b:best) if(b.block==duct && (tail[b.x+w*b.y]||taps.contains(b.x+w*b.y))) original.add(b);
        int bestValue=trunkValue(original,lanes,oldLength);
        Seq<BuildPlan> choice=null;
        int[] prev=new int[n];
        for(int dir:new int[]{exit%w==0?2:0,exit/w==0?3:1}){
            int across=dir%2==0?(exit/w==0?1:3):(exit%w==0?0:2);
            int side=dx[across]+w*dy[across], back=-dx[dir]-w*dy[dir];
            int span=dir%2==0?h:w, depth=dir%2==0?w:h;
            if(span<lanes || depth<=lanes) continue;
            taps.sort(Comparator.comparingInt(p->axis(p,across)));
            int[] depths=taps.stream().mapToInt(p->axis(p,dir)).sorted().toArray();
            // 在采矿群各支路的投影附近尝试公共转折位置，允许支路先远离出口。
            Set<Integer> bends=new LinkedHashSet<>();
            for(int k=0;k<=Math.min(lanes-1,5);k++){
                int v=depths[k*(lanes-1)/Math.min(lanes-1,5)];
                bends.add(v-1); bends.add(v+1);
            }
            bends.add(lanes);
            for(int j=0;j<Math.min(8,depth);j++) bends.add(depths[0]-j);
            for(int j=1;j<=4;j++) bends.add(depth*j/5);
            for(int bend:bends) for(int order=0;order<2;order++){
                if(bend<lanes-1 || bend>=depth) continue;
                boolean[] open=free.clone();
                Seq<BuildPlan> added=new Seq<>();
                boolean ok=true;
                // 各条线先预留并排直段，内侧依次提前一格转弯。
                for(int i=0;i<lanes && ok;i++) for(int j=0;j<bend-i;j++){
                    int p=exit+i*side+j*back;
                    if(!open[p]){ok=false;break;}
                    open[p]=false;
                    added.add(new BuildPlan(p%w,p/w,dir,duct));
                }
                for(int slot=0;slot<lanes && ok;slot++){
                    int i=order==0?slot:lanes-1-slot;
                    int tap=taps.get(i), target=exit+i*side+(bend-i)*back;
                    if(!open[target] && target!=tap){ok=false;break;}
                    // 从转折点向外扩展，优先沿相邻管道延伸，找不到直路再绕行。
                    Arrays.fill(prev,-1);
                    prev[target]=target;
                    queue[0]=target;
                    for(int a=0,b=1;a<b && prev[tap]<0;a++){
                        int p=queue[a];
                        for(int k=0;k<4;k++){
                            int d=switch(k){case 0->across;case 1->(dir+2)%4;case 2->dir;default->(across+2)%4;};
                            int q=step(p,d);
                            if(q<0 || prev[q]>=0 || (!open[q]&&q!=tap)) continue;
                            prev[q]=p;
                            queue[b++]=q;
                        }
                    }
                    if(prev[tap]<0){ok=false;break;}
                    for(int p=tap;;p=prev[p]){
                        int r=dir;
                        if(p!=target) for(int d=0;d<4;d++) if(step(p,d)==prev[p]) r=d;
                        added.add(new BuildPlan(p%w,p/w,r,duct));
                        open[p]=false;
                        if(p==target) break;
                    }
                }
                if(!ok || fixed.size+added.size>limit || added.size-lanes>oldLength+Math.max(8,oldLength/5)) continue;
                int value=trunkValue(added,lanes,added.size-lanes)-6*Math.max(0,added.size-lanes-oldLength);
                if(value>bestValue){choice=added;bestValue=value;}
            }
        }
        if(choice!=null){best.clear();best.addAll(fixed);best.addAll(choice);}
    }

    private int axis(int p,int d){
        return d%2==0?Math.abs(p%w-exit%w):Math.abs(p/w-exit/w);
    }

    private int trunkValue(Seq<BuildPlan> plans,int lanes,int length){
        Arrays.fill(parent,-1);
        for(BuildPlan b:plans) if(b.block==duct) parent[b.x+w*b.y]=b.rotation;
        int value=-length*6;
        for(BuildPlan b:plans) if(b.block==duct){
            int p=b.x+w*b.y,d=b.rotation,q=step(p,(d+1)%4);
            if(q>=0 && parent[q]==d) value+=3;
        }
        int longest=0;
        for(int d=0;d<4;d++) if(step(exit,d)<0){
            int across=d%2==0?(exit/w==0?1:3):(exit%w==0?0:2);
            int run=n,p=exit;
            for(int i=0;i<lanes;i++){
                int len=0;
                for(int q=p;q>=0&&parent[q]==d;q=step(q,(d+2)%4)) len++;
                run=Math.min(run,len);
                if(run==0) break;
                p=step(p,across);
            }
            longest=Math.max(longest,run);
        }
        return value+(longest>0?n*8+longest*lanes*2:0);
    }


    private void splitOnly(int limit,float capacity,float perHit){
        if(winning==null) return;
        float total=0;
        float largest=0;
        for(Site s:winning){
            total+=s.rate*perHit;
            largest=Math.max(largest,s.rate*perHit);
        }
        // 粉碎机允许最后一台跨过上限。
        if(total<=capacity+0.00001f || !bore && total-largest<capacity-0.00001f) return;
        float[] rates=new float[n];
        for(Site s:winning) rates[s.p]=s.rate*perHit;
        new Outputs(rates,capacity,limit).plan(total);
    }

    private final class Outputs {
        final float[] rates;
        final float cap;
        final int limit;
        final boolean[] open=pipe.clone(), served=new boolean[n];
        final int[] owner=new int[n], stamp=new int[n], group=new int[n], dist=new int[n];
        final int[] contacts=new int[n], path=new int[n];
        int serial, line, count, length;
        float load, delivered;
        Seq<BuildPlan> routes=new Seq<>();

        Outputs(float[] rates,float cap,int limit){
            this.rates=rates;
            this.cap=cap;
            this.limit=limit;
            Arrays.fill(owner,-1);
            for(BuildPlan b:best){
                if(b.block==duct) continue;
                b.block.iterateTaken(b.x,b.y,(x,y)->{
                    int p=x+w*y;
                    open[p]=false;
                    if(rates[b.x+w*b.y]>0) owner[p]=b.x+w*b.y;
                });
            }
        }

        int outlet(int direction,int index){
            if(direction%2==0) return index<h?exit+index*(exit/w==0?w:-w):-1;
            return index<w?exit+index*(exit%w==0?1:-1):-1;
        }

        // 同一边逐条开出口，先向内直走，到达采矿区后才向支路扩展。
        int straightEnd(int root,int direction,int depth,int trial){
            if(root<0 || !open[root]) return -1;
            Arrays.fill(parent,-1);
            int tip=root;
            parent[root]=-2;
            for(int j=1;j<depth && !touches(tip);j++){
                int q=step(tip,(direction+2)%4);
                if(q<0||!open[q]) break;
                parent[q]=tip;
                tip=q;
            }
            queue[0]=tip;
            for(int head=0,tail=1;head<tail;head++){
                int p=queue[head];
                if(touches(p)) return p;
                for(int d=0;d<4;d++){
                    int q=step(p,(direction+2+(trial%2==0?d:4-d))%4);
                    if(q<0||!open[q]||parent[q]!=-1) continue;
                    queue[tail++]=q;
                    parent[q]=p;
                }
            }
            return -1;
        }

        int trunkDepth(int direction){
            int depth=direction%2==0?w:h;
            for(Site s:winning){
                int gap=switch(direction){
                    case 0 -> w-2-s.p%w;
                    case 1 -> h-2-s.p/w;
                    case 2 -> s.p%w;
                    default -> s.p/w;
                };
                depth=Math.min(depth,gap);
            }
            return Math.max(1,depth);
        }

        // 优先全部并排，其次按相邻线路数与公共直管长度的乘积比较。
        int parallelScore(int lines){
            if(lines<2) return 0;
            Arrays.fill(dist,-1);
            for(BuildPlan b:routes) dist[b.x+b.y*w]=b.rotation;
            int bestRun=0;
            for(int d=0;d<4;d++){
                if(step(exit,d)>=0) continue;
                int run=Math.max(w,h);
                for(int i=0;i<lines && run>0;i++){
                    int p=outlet(d,i),len=0;
                    while(p>=0 && len<run && (p==exit&&dist[p]>=0||dist[p]==d)){
                        len++;
                        p=step(p,(d+2)%4);
                    }
                    run=len;
                    if(i>0 && run>0) bestRun=Math.max(bestRun,(i+1==lines?n:0)+(i+1)*run);
                }

            }
            return bestRun;
        }

        // 只重排采矿区以外的尾段。保留紧贴机器的一格，避免改变侧向进料。
        int depthAt(int p,int d){
            return d%2==0?Math.abs(p%w-exit%w):Math.abs(p/w-exit/w);
        }

        boolean bundle(int d,int lines,boolean[] available,int budget,int oldRun){
            int depth=trunkDepth(d)-1;
            if(depth*lines<=oldRun%n || lines<2) return false;
            int inward=(d+2)%4;
            int across=d%2==0?(exit/w==0?1:3):(exit%w==0?0:2);
            int along=dx[inward]+dy[inward]*w;
            int side=dx[across]+dy[across]*w;
            int span=d%2==0?h:w;
            Arrays.fill(dist,-1);
            for(BuildPlan b:routes){
                int p=b.x+w*b.y;
                dist[p]=b.rotation;
            }
            int[] starts=new int[lines];
            for(;depth*lines>oldRun%n;depth--){
                int count=0,keep=0,external=0;
                boolean ok=true;
                for(BuildPlan b:routes){
                    int p=b.x+w*b.y;
                    if(depthAt(p,d)<depth) continue;
                    if(step(p,b.rotation)<0) external++;
                    keep++;
                }
                if(lines-external<2) return false;
                // 切面每条线恰有一个向外的入口，禁止回流或合并。
                for(int j=0;j<span;j++){
                    int p=exit+depth*along+j*side;
                    if(dist[p-along]==inward){ok=false;break;}
                    if(dist[p]==d){
                        if(count==lines){ok=false;break;}
                        starts[count++]=j;
                    }
                }
                if(!ok||count!=lines-external) continue;
                int bend=depth-1,extra=0;
                Seq<BuildPlan> tail=new Seq<>();
                for(int i=0;i<count&&ok;i++){
                    int j=starts[i];
                    extra+=j-i;
                    if(keep+count*depth+extra>budget){ok=false;break;}
                    // 靠近鼠标侧的线路先转弯，后续线路错开一格。
                    for(int k=depth-1;k>=0;k--){
                        int p=exit+k*along+j*side;
                        if(k==bend && j>i){
                            for(;j>i;j--,p-=side){
                                if(!available[p]){ok=false;break;}
                                tail.add(new BuildPlan(p%w,p/w,(across+2)%4,duct));
                            }
                            bend--;
                        }
                        if(!ok||!available[p]){ok=false;break;}
                        tail.add(new BuildPlan(p%w,p/w,d,duct));
                    }
                    if(j!=i) ok=false;
                }
                if(!ok || (count==lines?n:0)+(bend+1)*count<=oldRun) continue;
                int depthAtCut=depth;
                routes.removeAll(b->depthAt(b.x+w*b.y,d)<depthAtCut);
                routes.addAll(tail);
                return true;
            }
            return false;
        }


        void plan(float total){
            Seq<BuildPlan> winner=null;
            float peak=-1;
            int bestRun=0;
            int cost=Integer.MAX_VALUE;
            boolean[] available=open.clone();
            int fixed=best.count(b->b.block!=duct);
            int normal=n>3000?2:8;
            int xDir=exit%w==0?2:0,yDir=exit/w==0?3:1;
            int first=trunkDepth(xDir)>=trunkDepth(yDir)?xDir:yDir;
            for(int trial=0;trial<normal+(n>3000?6:10);trial++){
                if(trial>=4 && trial<normal && peak>=total-0.0001f) continue;
                int variant=trial-normal;
                boolean constrained=variant>=(n>3000?4:8);
                int direction=variant<0?-1:variant%4<2?(exit%w==0?2:0):(exit/w==0?3:1);
                int edge=constrained?first:-1;
                if(constrained) direction=-1;
                int depth=direction<0?0:variant>=4?1:trunkDepth(direction);
                System.arraycopy(available,0,open,0,n);
                Arrays.fill(served,false);
                routes.clear();
                delivered=0;
                int penalty=0,lines=0;
                for(int i=0;i<Math.min(limit/6,Math.ceil(total/cap)*3+2);i++){
                    int root=direction<0?findOutlet(trial,i,edge):outlet(direction,i);
                    if(root<0) break;
                    int r=root%w==0?2:0;
                    if((root/w==0||root/w==h-1) && (root%w!=0&&root%w!=w-1||h>=w))
                        r=root/w==0?3:1;
                    if(direction>=0) r=direction;
                    line++;
                    load=0;
                    int before=routes.size;
                    // 从出口沿最短路径接入第一台，再从已铺设的整条线向外扩展。
                    int end;
                    if(direction>=0){
                        end=straightEnd(root,direction,depth,trial);
                        if(end<0) break;
                    }else{
                        end=root;
                        while(parent[end]!=end) end=parent[end];
                        for(int p=root,prev=-1;p>=0;){
                            int next=p==end?-1:parent[p];
                            parent[p]=prev;
                            prev=p;
                            p=next;
                        }
                    }
                    if(!attach(end,r,cap)){
                        if(direction>=0) break;
                        open[root]=false;
                        continue;
                    }
                    float target=trial%4>=2 ? Math.min(cap,Math.max(load,(total-delivered+load)/
                        Math.max(1,(int)Math.ceil((total-delivered+load)/cap))+0.01f)) : cap;
                    Arrays.fill(dist,Integer.MAX_VALUE);
                    int tail=0;
                    for(int j=before;j<routes.size;j++){
                        BuildPlan b=routes.get(j);
                        int p=b.x+w*b.y;
                        queue[tail++]=p;
                        dist[p]=0;
                    }
                    // 每接入一段就将它作为新的零距离起点，避免重复铺平行管道。
                    while(tail>0){
                        int pick=-1,nearest=Integer.MAX_VALUE;
                        for(int head=0;head<tail;head++){
                            int p=queue[head];
                            for(int d=0;d<4;d++){
                                int q=step(p,(d+trial)%4);
                                if(q<0||!open[q]||dist[q]<=dist[p]+1) continue;
                                dist[q]=dist[p]+1;
                                parent[q]=p;
                                queue[tail++]=q;
                            }
                        }
                        for(int j=0;j<n;j++){
                            int p=trial<4?j:n-1-j;
                            if(!open[p]||dist[p]>=nearest||!touches(p)) continue;
                            nearest=dist[p];
                            pick=p;
                        }
                        if(pick<0) break;
                        // 最近的机器若超出余量，尝试其他机器。
                        if(!attach(pick,r,target)){
                            boolean found=false;
                            for(int p=0;p<n;p++) if(open[p]&&dist[p]<Integer.MAX_VALUE&&touches(p)&&attach(p,r,target)){
                                found=true;break;
                            }
                            if(!found) break;
                        }
                        tail=0;
                        for(int j=0;j<length;j++){
                            dist[path[j]]=0;
                            queue[tail++]=path[j];
                        }
                    }
                    lines++;
                    penalty+=8+2*offset(root)+Math.round(16*Math.max(0,load-cap));
                    if(routes.size+fixed>limit || delivered>=total-0.0001f) break;
                }
                if(routes.size+fixed>limit||delivered<=0) continue;
                int run=parallelScore(lines);
                if(lines>1){
                    if(bundle(first,lines,available,limit-fixed,run) ||
                       bundle(first==xDir?yDir:xDir,lines,available,limit-fixed,run)){
                        run=parallelScore(lines);
                    }
                }
                int price=routes.size+penalty;
                if(delivered<peak-0.0001f) continue;
                if(Math.abs(delivered-peak)<0.0001f && (run<bestRun || run==bestRun&&price>=cost)) continue;
                bestRun=run;
                winner=new Seq<>();
                for(BuildPlan b:best) if(b.block!=duct && (rates[b.x+w*b.y]==0||served[b.x+w*b.y])) winner.add(b);
                winner.addAll(routes);
                peak=delivered;
                cost=price;
            }
            // 无法完整布线时，只保留有独立输出能力的机器。
            best.clear();
            if(winner==null) return;
            // 角上的主管和最近的同边出口朝向一致，方便并排续接。
            BuildPlan main=null;
            int direction=-1, nearest=Integer.MAX_VALUE;
            for(BuildPlan b:winner) if(b.block==duct){
                int p=b.x+w*b.y;
                if(p==exit) main=b;
                else if(step(p,b.rotation)<0 && step(exit,b.rotation)<0 && offset(p)<nearest){
                    direction=b.rotation;
                    nearest=offset(p);
                }
            }
            if(main!=null && direction>=0) main.rotation=direction;
            best.addAll(winner);
        }

        boolean touches(int p){
            for(int d=0;d<4;d++){
                int q=step(p,d);
                if(q>=0&&owner[q]>=0&&!served[owner[q]]) return true;
            }
            return false;
        }

        int offset(int p){
            return Math.abs(p%w-exit%w)+Math.abs(p/w-exit/w);
        }

        int findOutlet(int trial,int index,int edge){
            int tail=0,root=-1,price=Integer.MAX_VALUE;
            Arrays.fill(parent,-1);
            for(int p=0;p<n;p++) if(open[p]&&touches(p)){
                queue[tail++]=parent[p]=p;
                dist[p]=0;
            }
            for(int head=0;head<tail;head++){
                int p=queue[head];
                if(edge>=0?step(p,edge)<0:(p%w==0||p%w==w-1||p/w==0||p/w==h-1)){
                    if(index==0&&p==exit) return p;
                    int value=dist[p]+offset(p)*(trial%2==0?4:1);
                    if(value<price){price=value;root=p;}
                }
                for(int d=0;d<4;d++){
                    int q=step(p,(d+trial)%4);
                    if(q<0||!open[q]||parent[q]>=0) continue;
                    parent[q]=p;
                    dist[q]=dist[p]+1;
                    queue[tail++]=q;
                }
            }
            return root;
        }

        boolean attach(int p,int rotation,float target){
            count=length=0;
            serial++;
            float sum=load;
            for(int a=p;a>=0&&open[a];a=parent[a]){
                path[length++]=a;
                // 侧面也可能进料。跨线相邻的机器在每条线上都预留满负载。
                for(int d=0;d<4;d++){
                    int q=step(a,d);
                    if(q<0) continue;
                    int m=owner[q];
                    if(m<0||group[m]==line||stamp[m]==serial) continue;
                    stamp[m]=serial;
                    contacts[count++]=m;
                    if(sum>=target-0.00001f) return false;
                    sum+=rates[m];
                    if((bore || target<cap) && sum>target+0.00001f) return false;
                }
            }
            for(int i=0;i<count;i++){
                int m=contacts[i];
                group[m]=line;
                if(!served[m]) delivered+=rates[m];
                served[m]=true;
            }
            load=sum;
            for(int i=0;i<length;i++){
                int a=path[i],r=rotation;
                open[a]=false;
                if(parent[a]>=0) for(int d=0;d<4;d++) if(step(a,d)==parent[a]) r=d;
                routes.add(new BuildPlan(a%w,a/w,r,duct));
            }
            return true;
        }
    }
    private int step(int p,int r){
        return neighbors[4*p+r];
    }

    private int gap(Site s){
        int i=s.p*8+s.rotation*2;
        return Math.max(lengths[i],lengths[i+1]);
    }

    private boolean sight(Site s,boolean reserve){
        for(int j=0;j<2;j++){
            int steps=lengths[s.p*8+s.rotation*2+j]-1;
            int q=edge(s.p,s.rotation*2+j);
            for(int i=0;i<steps&&q>=0;i++,q=step(q,s.rotation)){
                if(occupied[q] && q!=exit) return false;
                if(reserve) ray[q]=true;
            }
        }
        return true;
    }

    private void solve(int limit){
        if(!pipe[exit] || sites.isEmpty()) return;
        int trials=n>4000?4:gas?14:bore?10:6;
        for(int trial=0;trial<trials;trial++){
            int order=trial;
            sites.sort(Comparator.comparingDouble((Site s)->-s.rate)
                .thenComparingInt(s->bore?Math.abs(gap(s)-(gas?2:1)-order%4):0).thenComparingInt(s->switch(order){
                case 0 -> s.p;
                case 1 -> -s.p;
                case 2 -> (s.p%w)*h+s.p/w;
                case 3 -> -(s.p%w)*h-s.p/w;
                default -> Integer.rotateLeft(s.p*0x9e3779b9,order*3);
            }));
            Arrays.fill(occupied,false);
            Arrays.fill(ray,false);
            occupied[exit]=true;
            List<Site> chosen=new ArrayList<>();
            for(Site s:sites){
                int p=s.p;
                if(gas && trial>=8 && ((s.rotation%2==0?p/w:p%w)+trial/2)%3!=0) continue;
                if(occupied[p]||occupied[p+1]||occupied[p+w]||occupied[p+w+1]) continue;
                if(bore && (ray[p]||ray[p+1]||ray[p+w]||ray[p+w+1]||!sight(s,false))) continue;
                if(bore) sight(s,true);
                mark(p,true);
                chosen.add(s);
            }
            occupied[exit]=false;
            for(int pass=0;pass<3 && !chosen.isEmpty();pass++){
                int before=chosen.size();
                route(chosen,trial,limit);
                if(chosen.size()==before) break;
                Arrays.fill(occupied,false);
                for(Site s:chosen) mark(s.p,true);
            }
        }
        if(bore && winning!=null){
            refining=true;
            compact(limit);
            followWall(limit);
        }
    }

    private int lateral(Site s){
        return s.rotation%2==0?s.p/w:s.p%w;
    }

    private int depth(Site s){
        return s.rotation%2==0?s.p%w:s.p/w;
    }

    // 对墙面每两格取一条采矿带，用动态规划在相邻带间选择最平顺的阶梯。
    private void followWall(int limit){
        minimum=(int)Math.ceil(score*0.9);
        layoutCost=costOf(winning,best);
        contour=true;
        List<Site> original=winning;
        for(preferred=0;preferred<4;preferred++){
            int count=0;
            for(Site s:original) if(s.rotation==preferred) count++;
            if(count<2) continue;
            for(int parity=0;parity<2;parity++){
                List<Site> options=new ArrayList<>();
                for(Site s:sites) if(s.rotation==preferred && lateral(s)%2==parity &&
                    s.p!=exit && s.p+1!=exit && s.p+w!=exit && s.p+w+1!=exit) options.add(s);
                options.sort(Comparator.comparingInt(this::lateral));
                int[] value=new int[options.size()],prev=new int[options.size()];
                int end=-1;
                for(int i=0;i<options.size();i++){
                    Site s=options.get(i);
                    int gain=(int)s.rate*40-distanceCost(s)-(gas&&gap(s)==1?12:0);
                    prev[i]=-1;
                    value[i]=gain;
                    for(int j=i-1;j>=0;j--){
                        Site t=options.get(j);
                        int delta=lateral(s)-lateral(t);
                        if(delta==0) continue;
                        int offset=Math.abs(depth(s)-depth(t));
                        int candidate=value[j]+gain+(delta==2?14:0)-Math.min(24,offset*6);
                        if(candidate>value[i]){value[i]=candidate;prev[i]=j;}
                        if(delta>12 && j<i-64) break;
                    }
                    if(end<0||value[i]>value[end]) end=i;
                }
                List<Site> line=new ArrayList<>();
                for(int i=end;i>=0;i=prev[i]) line.add(options.get(i));
                if(line.isEmpty() || !rebuild(line)) continue;
                List<Site> combined=new ArrayList<>(line);
                for(Site s:original){
                    if(s.rotation==preferred) continue;
                    int p=s.p;
                    if(occupied[p]||occupied[p+1]||occupied[p+w]||occupied[p+w+1]||
                        ray[p]||ray[p+1]||ray[p+w]||ray[p+w+1]||!sight(s,false)) continue;
                    mark(p,true);sight(s,true);combined.add(s);
                }
                evaluate(combined,limit);
                if(line.size()!=combined.size()) evaluate(line,limit);
            }
            evaluate(original,limit);
        }
        refineBands(limit);
        contour=false;
    }

    // 每段可以独立改变间距，避免拐角处的一台机器锁住整面墙。
    private void refineBands(int limit){
        Site[] lookup=new Site[n*4];
        for(Site s:sites) lookup[s.p*4+s.rotation]=s;
        List<Site> seeds=new ArrayList<>(winning);
        seeds.sort(Comparator.comparingInt(this::distanceCost).reversed());
        int budget=Math.min(24,Math.max(3,24000/n));
        Set<Site> done=new HashSet<>();
        Set<List<Site>> tested=new HashSet<>();
        for(Site seed:seeds){
            if(budget<=0) break;
            if(!done.add(seed)) continue;
            preferred=seed.rotation;
            List<Site> band=new ArrayList<>();
            band.add(seed);
            for(int k=0;k<band.size();k++){
                Site a=band.get(k);
                for(Site b:seeds){
                    if(b.rotation!=preferred||done.contains(b)) continue;
                    if(Math.abs(lateral(a)-lateral(b))>3||Math.abs(depth(a)-depth(b))>1) continue;
                    band.add(b);
                    done.add(b);
                }
            }
            for(int gapTarget=gas?2:1;gapTarget<=3&&budget>0;gapTarget++){
                List<Site> moved=new ArrayList<>(winning);
                for(Site a:band){
                    int index=moved.indexOf(a);
                    if(index<0) continue;
                    int pos=a.p;
                    for(int j=gap(a);j>gapTarget;j--){
                        pos=step(pos,preferred);
                        if(pos<0) break;
                        Site b=lookup[pos*4+preferred];
                        if(b!=null && b.rate==a.rate && gap(b)==j-1 && channels(b)) moved.set(index,b);
                    }
                }
                if(!tested.add(moved)) continue;
                if(!rebuild(moved)) continue;
                budget--;
                if(gas) route(new ArrayList<>(moved),27,limit);
                route(new ArrayList<>(moved),28,limit);
                if(winning.size()==moved.size() && winning.containsAll(moved) && !moved.equals(seeds)) break;
            }
        }
    }

    private boolean channels(Site s){
        boolean back=false,front=false;
        for(int i=0;i<2;i++){
            int a=edge(s.p,2*((s.rotation+2)%4)+i),b=edge(s.p,2*s.rotation+i);
            back|=a>=0&&pipe[a];
            front|=b>=0&&liquid[b];
        }
        return back&&(!gas||front);
    }

    private void evaluate(List<Site> group,int limit){
        int hits=0;
        for(Site s:group) hits+=s.rate;
        if(hits<minimum || !rebuild(group)) return;
        route(new ArrayList<>(group),17,limit);
        if(gas) route(new ArrayList<>(group),2,limit);
    }

    private int costOf(List<Site> group,Seq<BuildPlan> plans){
        int cost=plans.size*2,hits=0;
        boolean[] ducts=new boolean[n],rows=new boolean[h],cols=new boolean[w];
        int nr=0,nc=0;
        for(BuildPlan plan:plans){
            if(plan.block==duct) ducts[plan.x+w*plan.y]=true;
            if(plan.block==beamNode){
                if(!rows[plan.y]){rows[plan.y]=true;nr++;}
                if(!cols[plan.x]){cols[plan.x]=true;nc++;}
            }
        }
        for(Site s:group){
            hits+=s.rate;
            cost+=distanceCost(s);
            int back=2*((s.rotation+2)%4),a=edge(s.p,back),b=edge(s.p,back+1);
            if((a<0||!ducts[a])&&(b<0||!ducts[b])) cost+=9;
            for(Site t:group) if(t.rotation==s.rotation && lateral(t)-lateral(s)==2){
                cost+=Math.min(15,Math.abs(depth(t)-depth(s))*5);
            }
        }
        return cost+8*Math.min(nr,nc)-hits*40;
    }

    private int distanceCost(Site s){
        int cost=0;
        for(int i=0;i<2;i++){
            int distance=lengths[8*s.p+2*s.rotation+i];
            if(distance>0){
                int extra=Math.max(0,distance-(gas?2:1));
                cost+=extra*extra*5+distance-1;
            }
        }
        return cost;
    }

    // 沿光束向前移动，保留同一矿格；两束中任意一束被挡都放弃该位置。
    private void compact(int limit){
        Site[] lookup=new Site[n*4];
        for(Site s:sites) lookup[4*s.p+s.rotation]=s;
        int budget=Math.min(48,Math.max(8,48000/n));
        List<Site> priority=new ArrayList<>(winning);
        priority.sort(Comparator.comparingInt(this::distanceCost).reversed());
        if(gas){
            // 仅移动同一段墙的相邻钻机。轮廓突变、跨过空白地段时另起一组。
            Set<Site> visited=new HashSet<>();
            for(Site seed:priority){
                if(!visited.add(seed)||gap(seed)<=2) continue;
                List<Site> group=new ArrayList<>();
                group.add(seed);
                for(int i=0;i<group.size();i++){
                    Site a=group.get(i);
                    for(Site b:priority){
                        if(a.rotation!=b.rotation||visited.contains(b)) continue;
                        int x=a.p%w-b.p%w,y=a.p/w-b.p/w;
                        if(Math.abs(a.rotation%2==0?y:x)>3||Math.abs(a.rotation%2==0?x:y)>2) continue;
                        group.add(b);visited.add(b);
                    }
                }
                if(group.size()<2) continue;
                for(int space=1;space<=2;space++){
                    List<Site> moved=new ArrayList<>(winning);
                    for(Site s:group){
                        int index=moved.indexOf(s);
                        if(index<0) continue;
                        int p=s.p;
                        for(int j=1;j<gap(s)-space;j++){
                            p=step(p,s.rotation);
                            if(p<0) break;
                            Site c=lookup[4*p+s.rotation];
                            if(c!=null&&c.rate==s.rate&&gap(c)==gap(s)-j) moved.set(index,c);
                        }
                    }
                    if(moved.equals(winning)||!rebuild(moved)) continue;
                    int trial=winningTrial;
                    for(int d=0;d<4;d++) route(new ArrayList<>(moved),trial^d,limit);
                    route(new ArrayList<>(moved),17,limit);
                    route(new ArrayList<>(moved),19+2*seed.rotation,limit);
                }
            }
        }
        for(int round=0;round<budget;round++){
            int single=round-7;
            if(single>=priority.size()*3) break;
            Site target=single<0?null:priority.get(single%priority.size());
            int clearance=round==1?0:round==2?2:gas?1:0;
            if(single>=0 && single/priority.size()==2) clearance=0;
            List<Site> moved=new ArrayList<>(winning);
            Arrays.fill(occupied,false);
            Arrays.fill(ray,false);
            for(Site s:moved){mark(s.p,true);sight(s,true);}
            boolean changed=false;
            for(int i=0;i<moved.size();i++){
                Site s=moved.get(i);
                if(round>=3 && round<7 && s.rotation!=round-3) continue;
                if(target!=null){
                    if(s.rotation!=target.rotation) continue;
                    int lateral=s.rotation%2==0?s.p/w-target.p/w:s.p%w-target.p%w;
                    if(lateral!=0) continue;
                    if(single/priority.size()==1) clearance=Math.max(0,gap(s)-2);
                }
                if(gap(s)<=clearance+1) continue;
                mark(s.p,false);
                int p=s.p;
                for(int j=1;j<gap(s)-clearance;j++){
                    p=step(p,s.rotation);
                    if(p<0) break;
                    Site candidate=lookup[p*4+s.rotation];
                    if(candidate==null || candidate.rate!=s.rate) continue;
                    if(occupied[p]||occupied[p+1]||occupied[p+w]||occupied[p+w+1]||
                       exit==p||exit==p+1||exit==p+w||exit==p+w+1) continue;
                    int a=s.p*8+s.rotation*2,b=p*8+s.rotation*2;
                    if((lengths[a]>0 && lengths[b]!=lengths[a]-j) ||
                       (lengths[a+1]>0 && lengths[b+1]!=lengths[a+1]-j)) continue;
                    moved.set(i,candidate);
                }
                mark(moved.get(i).p,true);
                changed|=moved.get(i)!=s;
            }
            if(!changed) continue;
            Arrays.fill(ray,false);
            boolean clear=true;
            for(Site s:moved) if(!sight(s,true)){clear=false;break;}
            if(clear){
                int trial=winningTrial;
                if(gas && (round<3 || n<1500)) route(new ArrayList<>(moved),trial^1,limit);
                route(moved,trial,limit);
            }
        }
    }

    private boolean rebuild(List<Site> moved){
        Arrays.fill(occupied,false);
        Arrays.fill(ray,false);
        for(Site s:moved){
            int p=s.p;
            if(occupied[p]||occupied[p+1]||occupied[p+w]||occupied[p+w+1]) return false;
            mark(p,true);
        }
        if(occupied[exit]) return false;
        for(Site s:moved) if(!sight(s,true)) return false;
        return true;
    }

    private void mark(int p,boolean b){
        occupied[p]=occupied[p+1]=occupied[p+w]=occupied[p+w+1]=b;
    }

    // 枚举 2×2 建筑四边各两格。
    private int edge(int p,int i){
        int r=i/2;
        return step(p+(r==0?1:r==2?0:i%2)+(r==1?1:r==3?0:i%2)*w,r);
    }

    // 新接入的整段路径都可作下一条支路的起点。只更新距离缩短的格子。
    private void extend(int[] tree,int[] distance,int tail,boolean[] pipes,int trial){
        boolean laser=tree==beam;
        for(int head=0;head<tail;head++){
            int p=queue[head];
            for(int d=0;d<4;d++){
                int q=p;
                for(int j=0;j<(laser?range:1);j++){
                    q=step(q,(d+trial)%4);
                    if(q<0 || occupied[q] || laser&&opaque[q]) break;
                    if(laser ? !node[q]||pipes[q]||ray[q]&&beamNode.solid : !pipe[q]||pipes[q]||ray[q]&&duct.solid) continue;
                    // 更近的中继已经覆盖同一方向的剩余射程。
                    if(laser && distance[q]<distance[p]) break;
                    if(distance[q]<=distance[p]+1) continue;
                    tree[q]=p;
                    distance[q]=distance[p]+1;
                    queue[tail++]=q;
                }
            }
        }
    }

    private void join(int p,int[] tree,int[] distance,boolean[] pipes,int trial){
        int tail=0;
        while(distance[p]>0){
            distance[p]=0;
            queue[tail++]=p;
            p=tree[p];
        }
        if(tail>0) extend(tree,distance,tail,pipes,trial);
    }

    private int nearest(Site s,int[] distance){
        int best=Integer.MAX_VALUE;
        for(int i=0;i<8;i++){
            int q=edge(s.p,i);
            if(q>=0) best=Math.min(best,distance[q]);
        }
        return best;
    }

    // 尝试移除单个中继，沿实际光束方向重新检查所有机器。
    private void prune(boolean[] powered,List<Site> chosen){
        int[] seen=new int[n], supplied=new int[n];
        int seed=-1;
        for(int p=0;p<n;p++) if(powered[p]){seed=p;break;}
        for(int skip=0;skip<n;skip++) if(powered[skip]){
            int start=seed;
            if(skip==seed){
                start=-1;
                for(int q=skip+1;q<n;q++) if(powered[q]){start=q;break;}
                if(start<0) return;
            }
            int stamp=skip+1,tail=1;
            queue[0]=start;
            seen[start]=stamp;
            for(int head=0;head<tail;head++){
                for(int d=0;d<4;d++){
                    int q=queue[head];
                    for(int j=0;j<range;j++){
                        q=step(q,d);
                        if(q<0||opaque[q]) break;
                        if(occupied[q]){supplied[q]=stamp;break;}
                        if(q!=skip&&powered[q]){
                            if(seen[q]!=stamp){seen[q]=stamp;queue[tail++]=q;}
                            break;
                        }
                    }
                }
            }
            boolean ok=true;
            for(Site s:chosen){
                int p=s.p;
                if(supplied[p]!=stamp&&supplied[p+1]!=stamp&&supplied[p+w]!=stamp&&supplied[p+w+1]!=stamp){
                    ok=false;break;
                }
            }
            if(ok){
                for(int p=0;p<n;p++) if(powered[p]&&seen[p]!=stamp) powered[p]=false;
                seed=start;
            }
        }
    }

    // 从边界选一个入口，后续支路就近接入已有供氢管。只在分叉和设备接口使用路由器。
    private final class Hydrogen {
        final boolean[] used=new boolean[n];
        final int[] tap=new int[n],prev=new int[n],dist=new int[n];
        final boolean[] items;
        int root;

        boolean available(int p){
            return liquid[p]&&!items[p]&&!occupied[p]&&(!ray[p]||!reinforcedLiquidRouter.solid);
        }

        void grow(int tail){
            for(int i=0;i<tail;i++){
                int p=queue[i];
                for(int r=0;r<4;r++){
                    int q=step(p,r);
                    if(q<0||dist[q]<=dist[p]+1||!available(q)) continue;
                    dist[q]=dist[p]+1;
                    prev[q]=p;
                    queue[tail++]=q;
                }
            }
        }

        Hydrogen(boolean[] items,List<Site> chosen,boolean layered){
            this.items=items;
            Arrays.fill(tap,-1);
            Arrays.fill(dist,Integer.MAX_VALUE);
            int tail=0;
            for(int p=0;p<n;p++) if((p%w==0||p%w==w-1||p/w==0||p/w==h-1)&&available(p)){
                dist[p]=0;prev[p]=p;queue[tail++]=p;
            }
            grow(tail);
            int closest=-1;
            for(Site s:chosen) if(feed[s.p]>=0) for(int i=0;i<8;i++){
                int p=edge(s.p,i);
                if(p>=0&&dist[p]<Integer.MAX_VALUE&&(closest<0||dist[p]<dist[closest])) closest=p;
            }
            if(closest<0) return;
            root=closest;
            while(prev[root]!=root) root=prev[root];
            Arrays.fill(dist,Integer.MAX_VALUE);
            dist[root]=0;used[root]=true;queue[0]=root;grow(1);
            for(Site s:chosen){
                if(feed[s.p]<0) continue;
                int t=-1,price=Integer.MAX_VALUE;
                for(int i=0;i<8;i++){
                    int q=edge(s.p,i);
                    if(q<0||dist[q]==Integer.MAX_VALUE) continue;
                    int cost=dist[q]+(layered&&i/2!=s.rotation?4:0);
                    if(cost<price){price=cost;t=q;}
                }
                if(t<0) continue;
                tap[s.p]=t;
                tail=0;
                while(!used[t]){
                    used[t]=true;dist[t]=0;queue[tail++]=t;
                    t=prev[t];
                }
                grow(tail);
            }
        }

        void emit(Seq<BuildPlan> result,List<Site> chosen){
            Arrays.fill(used,false);
            int[] outputs=new int[n],rotation=new int[n];
            boolean[] taps=new boolean[n];
            for(Site s:chosen){
                int p=tap[s.p];
                taps[p]=true;
                while(!used[p]){
                    used[p]=true;
                    if(p==root) break;
                    int q=prev[p];
                    outputs[q]++;
                    for(int r=0;r<4;r++) if(step(q,r)==p) rotation[q]=r;
                    p=q;
                }
            }
            // 先处理上游。强化导管只能从背面接受路由器供液，替换后需继续检查下一格。
            boolean[] routers=new boolean[n];
            routers[root]=true;
            int tail=1;
            queue[0]=root;
            for(int head=0;head<tail;head++){
                int p=queue[head];
                for(int r=0;r<4;r++){
                    int q=step(p,r);
                    if(q<0||!used[q]||prev[q]!=p) continue;
                    routers[q]=taps[q] || outputs[q]>1 || (routers[p] && rotation[q]!=r);
                    queue[tail++]=q;
                }
            }
            // 统计实际相邻的所有供氢点，先尝试撤掉只服务一台钻机的路由器。
            int[] coverage=new int[chosen.size()], neighbours=new int[n], adjacent=new int[4*n];
            for(int i=0;i<chosen.size();i++){
                int machine=chosen.get(i).p;
                for(int side=0;side<8;side++){
                    int q=edge(machine,side);
                    if(q>=0 && routers[q]){
                        coverage[i]++;
                        adjacent[4*q+neighbours[q]++]=i;
                    }
                }
            }
            // 最后一轮按供液顺序复查上游变成导管后解锁的转角。
            for(int degree=0;degree<=5;degree++){
                for(int k=1;k<tail;k++){
                    int p=queue[k];
                    if(!routers[p] || (degree<5 && neighbours[p]!=degree) || outputs[p]!=1) continue;
                    // 路由器下游的导管必须能从背面接收。
                    if(routers[prev[p]] && step(prev[p],rotation[p])!=p) continue;
                    boolean redundant=true;
                    for(int i=0;i<neighbours[p];i++){
                        if(coverage[adjacent[4*p+i]]==1){
                            redundant=false;
                            break;
                        }
                    }
                    if(!redundant) continue;
                    routers[p]=false;
                    for(int i=0;i<neighbours[p];i++) coverage[adjacent[4*p+i]]--;
                }
            }
            for(int p=0;p<n;p++) if(used[p]){
                boolean router=routers[p];
                result.add(new BuildPlan(p%w,p/w,router?0:rotation[p],router?reinforcedLiquidRouter:reinforcedConduit));
            }
        }

    }

    private void route(List<Site> chosen,int trial,int limit){
        // 初始搜索依赖删减后的列表继续迭代；只有后续独立候选可以跳过。
        if(refining && !attempts.add(new Attempt(List.copyOf(chosen),trial,contour?preferred:-1))) return;
        float required=contour?minimum:score;
        Arrays.fill(parent,-1);
        parent[exit]=exit;
        int[] distance=new int[n];
        Arrays.fill(distance,Integer.MAX_VALUE);
        distance[exit]=0;
        boolean[] used=new boolean[n];
        Hydrogen network=null;
        if(gas && trial%2==1){
            Arrays.fill(feed,0);
            used[exit]=true;
            // 额外尝试预留钻机背面出矿通道，防止氢气管绕到背面截断物品管道。
            if(trial>=17) for(Site s:chosen){
                if(trial>=19 && trial!=27 && s.rotation!=(trial-19)/2) continue;
                for(int i=0;i<2;i++){
                    int q=edge(s.p,2*((s.rotation+2)%4)+i);
                    if(q>=0) used[q]=true;
                }
            }
            network=new Hydrogen(used,chosen,trial==27);
            if(refining && !reachable(chosen,network,false,required)) return;
            used=network.used.clone();
        }
        if(gas && trial==28) for(Site s:chosen){
            for(int i=0;i<2;i++){
                int q=edge(s.p,s.rotation*2+i);
                if(q>=0 && q!=exit && liquid[q]) used[q]=true;
            }
        }
        queue[0]=exit;
        extend(parent,distance,1,used,trial);
        chosen.sort(Comparator.comparingInt(s->nearest(s,distance)));
        Arrays.fill(feed,-1);
        for(Site s:chosen){
            int nearest=-1;
            for(int i=0;i<8;i++){
                int p=edge(s.p,i);
                if(p<0 || parent[p]<0) continue;
                if(contour && i/2==(s.rotation+2)%4){
                    if(nearest<0 || distance[p]<distance[nearest]) nearest=p;
                }else if(!contour && (nearest<0 || distance[p]<distance[nearest])) nearest=p;
            }
            if(contour && nearest<0) for(int i=0;i<8;i++){
                int p=edge(s.p,i);
                if(p>=0&&parent[p]>=0&&(nearest<0||distance[p]<distance[nearest])) nearest=p;
            }
            feed[s.p]=nearest;
            if(nearest>=0) join(nearest,parent,distance,used,trial);
        }
        for(int p=0;p<n;p++) used[p]=distance[p]==0 || (network!=null && network.used[p]);
        if(refining && !reachable(chosen,network,true,required)) return;
        if(gas && network==null){
            network=new Hydrogen(used,chosen,trial==28);
            if(refining && !reachable(chosen,network,true,required)) return;
        }
        if(gas) for(int p=0;p<n;p++) if(network.used[p]) used[p]=true;
        // 电网从机器附近开始，无需把节点沿着输出管道一路带到鼠标。
        int root=-1,min=Integer.MAX_VALUE;
        int[] hits=new int[n];
        for(Site s:chosen) if(feed[s.p]>=0) for(int i=0;i<8;i++){
            int q=edge(s.p,i);
            for(int j=0;j<range && q>=0&&!occupied[q]&&!opaque[q];j++,q=step(q,i/2)){
                if(node[q]&&!used[q]&&(!ray[q]||!beamNode.solid)) hits[q]++;
            }
        }
        int rail=-1;
        if(contour){
            int[] cover=new int[preferred%2==0?w:h];
            int max=0;
            for(Site s:chosen) if(s.rotation==preferred){
                int[] seen=new int[range];
                for(int side=0;side<2;side++){
                    int r=(preferred+2)%4,q=edge(s.p,2*r+side);
                    for(int j=0;j<range&&q>=0&&!opaque[q]&&!occupied[q];j++,q=step(q,r)){
                        if(hits[q]==0 || seen[j]!=0) continue;
                        seen[j]=1;
                        int axis=preferred%2==0?q%w:q/w;
                        int value=cover[axis]+=2*range-j;
                        if(value>max){rail=axis;max=value;}
                    }
                }
            }
        }
        for(int p=0;p<n;p++) if(hits[p]>0){
            int d=Math.abs(p%w-exit%w)+Math.abs(p/w-exit/w)-hits[p]*(trial%2==0?range:1);
            if(rail==(preferred%2==0?p%w:p/w)) d-=n;
            if(d<min){root=p;min=d;}
        }
        if(root<0){chosen.clear();return;}
        Arrays.fill(beam,-1);
        Arrays.fill(distance,Integer.MAX_VALUE);
        beam[root]=root;distance[root]=0;queue[0]=root;
        extend(beam,distance,1,used,trial);
        boolean[] kept=new boolean[n];
        boolean[] powered=new boolean[n];
        float rate=0;
        for(Iterator<Site> it=chosen.iterator();it.hasNext();){
            Site s=it.next();
            int link=-1,price=Integer.MAX_VALUE;
            for(int i=0;i<8;i++){
                int q=edge(s.p,i);
                for(int j=0;j<range && q>=0&&!occupied[q]&&!opaque[q];j++,q=step(q,i/2)){
                    if(beam[q]<0) continue;
                    int value=distance[q]*10-hits[q];
                    if(rail==(preferred%2==0?q%w:q/w)) value-=6;
                    if(value<price){price=value;link=q;}
                }
            }
            if(link<0 || feed[s.p]<0 || gas&&network.tap[s.p]<0){it.remove();continue;}
            rate+=s.rate;
            join(link,beam,distance,used,trial);
            for(int q=link;!powered[q];q=beam[q]) powered[q]=true;
            for(int q=feed[s.p];!kept[q];q=parent[q]) kept[q]=true;
        }
        if(rate<=0 || rate<required) return;
        if(chosen.size()<=96) prune(powered,chosen);
        Seq<BuildPlan> result=new Seq<>();
        for(Site s:chosen) result.add(new BuildPlan(s.p%w,s.p/w,s.rotation,bore?plasmaBore:cliffCrusher));
        if(gas) network.emit(result,chosen);
        for(int p=0;p<n;p++){
            if(powered[p]) result.add(new BuildPlan(p%w,p/w,0,beamNode));
            if(!kept[p]) continue;
            int r=exit%w==0?2:0;
            if(p==exit && h>=w) r=exit/w==0?3:1;
            if(p!=exit) for(int d=0;d<4;d++) if(step(p,d)==parent[p]) r=d;
            result.add(new BuildPlan(p%w,p/w,r,duct));
        }
        if(contour){
            int cost=costOf(chosen,result);
            if(result.size<=limit && cost<layoutCost){
                layoutCost=cost;
                winning=new ArrayList<>(chosen);
                best.clear();best.addAll(result);
            }
            return;
        }
        int cost=0;
        if(bore){
            for(Site s:chosen) cost+=distanceCost(s);
            cost+=result.size;
        }
        if(result.size<=limit && (rate>score || cost<bestDistance || cost==bestDistance && result.size<best.size)){
            bestDistance=cost;
            winning=new ArrayList<>(chosen);winningTrial=trial;
            score=rate;best.clear();best.addAll(result);
        }
    }

    // 供电只会进一步排除机器，已无法达标时无需再搜索中继。
    private boolean reachable(List<Site> group,Hydrogen gasNet,boolean routed,float required){
        float upper=0;
        for(Site s:group){
            if(routed && feed[s.p]<0 || gasNet!=null && gasNet.tap[s.p]<0) continue;
            upper+=s.rate;
        }
        return upper>=required;
    }
}
