package com.projectai.scaffoldapp.module.system.service;

import com.projectai.scaffoldapp.common.core.exception.Problem;
import com.projectai.scaffoldapp.common.core.id.DateTimeIdGenerator;
import com.projectai.scaffoldapp.module.system.api.Actor;
import com.projectai.scaffoldapp.module.system.api.dictionary.*;
import com.projectai.scaffoldapp.module.system.dal.DictionaryStore;
import com.projectai.scaffoldapp.module.system.dal.DictionaryStore.*;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;

@Service
public class DictionaryService implements Dictionaries {
    private final DictionaryStore store;
    private final DictionaryCatalog fields;
    private final Catalog catalog;
    private final DateTimeIdGenerator ids;
    private final Changes changes;
    private record Snapshot(String version, List<Option> items, String defaultValue) {}
    private final Map<String,Snapshot> cache=Collections.synchronizedMap(new LinkedHashMap<>(64,.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String,Snapshot> eldest) { return size()>128; }
    });

    public DictionaryService(DictionaryStore store, DictionaryCatalog fields, Catalog catalog,
                             DateTimeIdGenerator ids, Changes changes) {
        this.store=store;
        this.fields=fields;
        this.catalog=catalog;
        this.ids=ids;
        this.changes=changes;
    }

    private DictionaryField authorized(String field,Actor actor) {
        check(field!=null,400);
        var declaration=fields.field(field);
        check(declaration!=null && catalog.enabled(declaration.permission())
                && actor.identity().has(declaration.permission()),403);
        return declaration;
    }

    private Map<String,String> resolve(Collection<String> keys) {
        var map=store.resolve(keys,false);
        check(map.size()==keys.size(),403);
        return map;
    }

    @Override @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public List<View> options(Actor actor,List<String> keys) {
        check(keys!=null && !keys.isEmpty() && keys.size()<=100 && new HashSet<>(keys).size()==keys.size(),400);
        keys.forEach(key -> authorized(key,actor));
        var bound=resolve(keys);
        var heads=store.heads(new TreeSet<>(bound.values()),false);
        var result=new HashMap<String,Snapshot>();
        var missing=new ArrayList<String>();
        for (var h:heads) {
            var stored=cache.get(h.id());
            if (stored!=null && stored.version().equals(h.version())) result.put(h.id(),stored);
            else missing.add(h.id());
        }
        var batch=store.entries(missing);
        Map<String,Head> byId=new HashMap<>();
        for (var h:heads) {
            byId.put(h.id(),h);
            if (result.containsKey(h.id())) continue;
            var entries=batch.getOrDefault(h.id(),List.of());
            var rules=new DictionaryRules(h.structure(),entries);
            var items=entries.stream().map(Entry::option)
                    .map(i -> new Option(i.value(),i.label(),i.parent(),i.color(),i.sort(),
                            h.enabled() && rules.active(i.value()),null)).toList();
            var snapshot=new Snapshot(h.version(),items,h.enabled()?rules.defaultValue(h.defaultItemId()):null);
            result.put(h.id(),snapshot);
            cache.put(h.id(),snapshot);
        }
        return keys.stream().map(key -> {
            var h=byId.get(bound.get(key));
            check(h!=null,503);
            var snapshot=result.get(h.id());
            return new View(key,h.code(),h.structure(),h.version(),snapshot.defaultValue(),snapshot.items());
        }).toList();
    }

    void invalidate(String id) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { cache.remove(id); }
        });
    }

    @Override @Transactional(propagation=Propagation.MANDATORY)
    public void validate(Map<String,List<String>> requested,Supplier<Map<String,Set<String>>> oldValues) {
        check(requested!=null && !requested.isEmpty(),400);
        var bound=resolve(requested.keySet());
        var keys=new TreeSet<>(bound.values());
        var heads=store.heads(keys,true).stream().collect(Collectors.toMap(Head::id,h -> h));
        check(heads.size()==keys.size(),409);
        var items=store.entries(keys,true);
        check(bound.equals(store.resolve(requested.keySet(),true)),409);
        var old=oldValues.get();
        requested.forEach((key,values) -> {
            var h=heads.get(bound.get(key));
            var field=fields.field(key);
            check(field!=null && catalog.enabled(field.permission()),403);
            var rules=new DictionaryRules(h.structure(),items.getOrDefault(h.id(),List.of()));
            check(values!=null && new HashSet<>(values).size()==values.size(),400);
            for (var value:values) {
                check(rules.leaf(value),400);
                check((h.enabled() && rules.active(value)) || old.getOrDefault(key,Set.of()).contains(value),409);
            }
        });
    }

    public record Count(String value,int count) {}
    public record References(boolean available,int bindings,List<String> positions,Integer total,List<Count> counts) {}
    private record Resource(String name,long id) {}

    private Map<String,Set<Long>> query(DictionaryField field) {
        try {
            var result=field.references();
            if (result==null || result.values().stream().anyMatch(Objects::isNull)) throw new Problem(503);
            return result;
        } catch (RuntimeException ex) {
            throw new Problem(503);
        }
    }

    References references(Head h,List<Entry> entries) {
        var bound=store.bindings().stream().filter(b -> b.dictId().equals(h.id())).toList();
        var positions=new LinkedHashSet<String>();
        var records=new HashMap<String,Set<Resource>>();
        var total=new HashSet<Resource>();
        boolean available=true;
        for (var binding:bound) {
            var field=fields.field(binding.field());
            if (field==null || !catalog.enabled(field.permission())) { available=false; continue; }
            positions.addAll(field.positions());
            if (h.builtin()) continue;
            String name=binding.field().substring(0,binding.field().lastIndexOf('.'));
            try {
                query(field).forEach((value,ids) -> {
                    var set=records.computeIfAbsent(value,k -> new HashSet<>());
                    for (var id:ids) {
                        var record=new Resource(name,id);
                        set.add(record);
                        total.add(record);
                    }
                });
            } catch (RuntimeException ex) { available=false; }
        }
        if (h.builtin() || !available) return new References(available,bound.size(),List.copyOf(positions),null,List.of());
        return new References(true,bound.size(),List.copyOf(positions),total.size(),entries.stream()
                .map(e -> e.option().value()).map(v -> new Count(v,records.getOrDefault(v,Set.of()).size())).toList());
    }

    void requireUnused(Head head,List<Entry> entries,Set<String> values) {
        if (values.isEmpty()) return;
        var refs=references(head,entries);
        check(refs.available(),503);
        check(refs.counts().stream().noneMatch(c -> values.contains(c.value()) && c.count()>0),409);
    }

    @Override public void bind(Actor actor,String dictId,String version,String field,String reason) {
        binding(actor,dictId,version,field,reason,true);
    }
    @Override public void unbind(Actor actor,String dictId,String version,String field,String reason) {
        binding(actor,dictId,version,field,reason,false);
    }

    private void binding(Actor actor,String dictId,String version,String key,String reason,boolean bind) {
        changes.dictionary(actor,bind?"bind":"unbind",dictId,reason,() -> {
            var h=store.lock(localId(dictId));
            check(!h.builtin(),403);
            match(version,number(h.version()));
            var field=fields.field(key);
            check(field!=null && !fields.builtin(key),503);
            if (bind) {
                check(catalog.enabled(field.permission()),403);
                store.bind(ids.nextIdStr(),dictId,key);
            } else {
                check(catalog.enabled(field.permission()),503);
                check(query(field).values().stream().allMatch(Set::isEmpty),409);
                check(store.unbind(dictId,key)==1,409);
            }
            store.update(h,false);
            invalidate(dictId);
            return new Changes.Changed<>(dictId,dictId,Map.of("field",key,"code",h.code(),
                    "version",String.valueOf(number(h.version())+1)));
        });
    }
}
