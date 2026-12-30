package com.projectai.scaffoldapp.module.system.service;

import com.projectai.scaffoldapp.common.core.exception.Problem;
import com.projectai.scaffoldapp.common.core.id.DateTimeIdGenerator;
import com.projectai.scaffoldapp.common.web.Pages;
import com.projectai.scaffoldapp.module.system.api.Actor;
import com.projectai.scaffoldapp.module.system.api.dictionary.Dictionaries.Option;
import com.projectai.scaffoldapp.module.system.dal.DictionaryStore;
import com.projectai.scaffoldapp.module.system.dal.DictionaryStore.*;
import java.util.*;
import java.util.function.UnaryOperator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;

@Service
public class DictionaryManager {
    public record Detail(Head head,List<Entry> items) {}
    public record Create(String code,String name,String structure,String description,String reason) {}
    public record Copy(String code,String name,String description,String reason) {}
    public record Edit(String name,String description,Boolean enabled,String reason) {}
    public record Save(Option option,Boolean makeDefault,String reason) {}
    public record Batch(List<Option> items,String reason) {}
    public record Reason(String reason) {}
    public record Result(String id,String version) {}

    private final DictionaryStore store;
    private final DictionaryService service;
    private final Changes changes;
    private final DateTimeIdGenerator ids;

    public DictionaryManager(DictionaryStore store,DictionaryService service,Changes changes,DateTimeIdGenerator ids) {
        this.store=store;
        this.service=service;
        this.changes=changes;
        this.ids=ids;
    }

    public Pages.Page<Head> list(String origin,String q,String cursor,int limit) {
        check(origin==null || Set.of("SYSTEM","BUSINESS").contains(origin),400);
        check(q.length()<=64,400);
        return Pages.page(store.list(origin,q.strip(),Pages.after(cursor),Pages.size(limit)+1),limit,Head::id);
    }

    private List<Entry> entries(String id) {
        return store.entries(List.of(id)).getOrDefault(id,List.of());
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Detail detail(String id) {
        localId(id);
        var h=store.heads(List.of(id),false).stream().findFirst().orElseThrow(() -> new Problem(404));
        return new Detail(h,entries(id));
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public DictionaryService.References references(String id) {
        var d=detail(id);
        return service.references(d.head(),d.items());
    }

    private Head locked(String id,String version) {
        var h=store.lock(localId(id));
        match(version,number(h.version()));
        return h;
    }

    public Result create(Actor actor,Create request) {
        return changes.dictionary(actor,"create","new",request.reason(),() -> createNew(request,null,List.of()));
    }

    public Result copy(Actor actor,String id,String version,Copy request) {
        return changes.dictionary(actor,"copy",id,request.reason(),() -> {
            var source=locked(id,version);
            return createNew(new Create(request.code(),request.name(),source.structure(),request.description(),request.reason()),
                    source,entries(id));
        });
    }

    private Changes.Changed<Result> createNew(Create request,Head source,List<Entry> originals) {
        check("TREE".equals(request.structure()) || "FLAT".equals(request.structure()),400);
        var allocated=ids.nextIds(1+originals.size());
        var copy=new ArrayList<Entry>();
        String def=null;
        for (int i=0;i<originals.size();i++) {
            var original=originals.get(i);
            String newId=Long.toString(allocated[i+1]);
            if (original.id().equals(source.defaultItemId())) def=newId;
            copy.add(new Entry(newId,original.option()));
        }
        var h=new Head(Long.toString(allocated[0]),DictionaryRules.code(request.code()),required(request.name(),32),
                "BUSINESS",request.structure(),DictionaryRules.optional(request.description()),true,def,"1");
        new DictionaryRules(h.structure(),copy).defaultValue(def);
        store.create(h);
        store.save(h.id(),List.of(),copy);
        var details=new LinkedHashMap<String,Object>();
        details.put("code",h.code());
        details.put("version","1");
        details.put("name",h.name());
        if (source!=null) {
            details.put("sourceId",source.id());
            details.put("items",copy.stream().map(Entry::id).toList());
        }
        return new Changes.Changed<>(new Result(h.id(),"1"),h.id(),details);
    }

    public Result edit(Actor actor,String id,String version,Edit request) {
        return update(actor,id,version,request.reason(),"edit",d -> {
            check(request.enabled()!=null,400);
            var h=d.head();
            return new Detail(new Head(h.id(),h.code(),required(request.name(),32),h.origin(),h.structure(),
                    DictionaryRules.optional(request.description()),request.enabled(),h.defaultItemId(),h.version()),d.items());
        });
    }

    public Result retire(Actor actor,String id,String version,Reason request) {
        return update(actor,id,version,request.reason(),"retire",d -> {
            check(d.items().isEmpty() && d.head().defaultItemId()==null
                    && store.bindings().stream().noneMatch(b -> b.dictId().equals(id)),409);
            return d;
        });
    }

    public Result append(Actor actor,String id,String version,Batch batch) {
        return update(actor,id,version,batch.reason(),"import",d -> {
            check(batch.items()!=null && !batch.items().isEmpty() && batch.items().size()<=100,400);
            var normalized=batch.items().stream().map(DictionaryRules::normalize).toList();
            var allocated=ids.nextIds(normalized.size());
            var items=new ArrayList<>(d.items());
            for (int i=0;i<allocated.length;i++) items.add(new Entry(Long.toString(allocated[i]),normalized.get(i)));
            return new Detail(d.head(),items);
        });
    }

    private Entry find(Detail d,String itemId) {
        localId(itemId);
        return d.items().stream().filter(e -> e.id().equals(itemId)).findFirst().orElseThrow(() -> new Problem(404));
    }

    public Result save(Actor actor,String id,String version,String itemId,Save input) {
        return update(actor,id,version,input.reason(),itemId==null?"item.add":"item.edit",d -> {
            var h=d.head();
            var option=DictionaryRules.normalize(input.option());
            check(input.makeDefault()!=null,400);
            var items=new ArrayList<>(d.items());
            String target=itemId==null?ids.nextIdStr():itemId;
            if (itemId!=null) {
                var prior=find(d,itemId);
                check(prior.option().value().equals(option.value()),400);
                items.remove(prior);
            }
            items.add(new Entry(target,option));
            var tree=new DictionaryRules(h.structure(),items);
            String def=h.defaultItemId();
            if (input.makeDefault()) {
                check(h.enabled() || target.equals(def),409);
                def=target;
            } else if (target.equals(def)) def=null;
            if (def!=null && !input.makeDefault()) {
                String previous=find(d,def).option().value();
                if (!tree.active(previous)) def=null;
            }
            return new Detail(new Head(h.id(),h.code(),h.name(),h.origin(),h.structure(),h.description(),
                    h.enabled(),def,h.version()),items);
        });
    }

    public Result remove(Actor actor,String id,String version,String itemId,Reason input) {
        return update(actor,id,version,input.reason(),"item.retire",d -> {
            var entry=find(d,itemId);
            var tree=new DictionaryRules(d.head().structure(),d.items());
            check(!itemId.equals(d.head().defaultItemId()) && tree.leaf(entry.option().value()),409);
            var items=new ArrayList<>(d.items());
            items.remove(entry);
            return new Detail(d.head(),items);
        });
    }

    private Result update(Actor actor,String id,String version,String reason,String action,UnaryOperator<Detail> edit) {
        return changes.dictionary(actor,action,id,reason,() -> {
            var h=locked(id,version);
            check(!h.builtin(),403);
            var before=new Detail(h,entries(id));
            var after=edit.apply(before);
            var previous=new DictionaryRules(h.structure(),before.items());
            var next=new DictionaryRules(h.structure(),after.items());
            next.defaultValue(after.head().defaultItemId());
            var lost=new HashSet<String>();
            for (Entry entry:before.items()) {
                String value=entry.option().value();
                if (previous.leaf(value) && !next.leaf(value)) {
                    check(!entry.id().equals(h.defaultItemId()),409);
                    lost.add(value);
                }
            }
            service.requireUnused(h,before.items(),lost);
            boolean retire="retire".equals(action);
            store.save(id,before.items(),after.items());
            store.update(after.head(),retire);
            service.invalidate(id);
            var result=new Result(id,String.valueOf(number(h.version())+1));
            var detail=Map.of("code",h.code(),"version",result.version(),"before",summary(before,after),
                    "after",retire?Map.of("retired",true):summary(after,before));
            return new Changes.Changed<>(result,id,detail);
        });
    }

    // 仅记录发生变化的选项，不记录备注、说明原文或请求体。
    private Map<String,Object> summary(Detail d,Detail other) {
        var h=d.head();
        var existing=new HashSet<>(other.items());
        var changed=d.items().stream().filter(e -> !existing.contains(e)).map(e -> {
            var o=e.option();
            return Map.of("id",e.id(),"value",o.value(),"label",o.label(),"parent",Objects.toString(o.parent(),""),
                    "sort",o.sort(),"enabled",o.enabled(),"color",o.color());
        }).toList();
        var summary=new LinkedHashMap<String,Object>();
        summary.put("name",h.name());
        summary.put("enabled",h.enabled());
        if (!Objects.equals(h.description(),other.head().description())) summary.put("descriptionChanged",true);
        summary.put("defaultItemId",h.defaultItemId());
        summary.put("items",changed);
        return summary;
    }
}
