package com.ca.attendance.export;

import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.common.*;
import com.ca.attendance.settings.WebSettingsStore;
import com.ca.attendance.settings.WebSettingsStore.Versioned;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import static com.ca.attendance.access.RolePermissionPolicy.*;

@Service
@Profile("web")
public class ReportTemplates {
    public static final String PREFIX="web.reports.";
    private static final Library EMPTY=new Library(List.of());
    private final WebSettingsStore store;
    public ReportTemplates(WebSettingsStore store) { this.store=store; }
    public record Template(String id,String name,ReportEngine.Config config,String ledger) {}
    public record Library(List<Template> items) {}
    public record Change(String revision,String id,String name,ReportEngine.Config config,String ledger,boolean remove) {}

    static boolean authorize() {
        var role=AuthContext.current().role();
        require(role,Permission.CUSTOM_EXPORT,"无权使用数据中心");
        return role==Role.ADMIN;
    }
    private String key(boolean shared) {
        return PREFIX+(shared ? "shared" : AuthContext.current().id());
    }
    public static void validateRestore(String key,Library library) {
        if (!key.matches("web[.]reports[.](shared|[1-9][0-9]*)") || library==null || library.items()==null || library.items().size()>100)
            throw ApiException.badRequest("模板库无效");
        var ids=new HashSet<String>();
        for (var item:library.items()) {
            if (item==null || item.id()==null || !ids.add(UUID.fromString(item.id()).toString())
                    || item.name()==null || item.name().isBlank() || item.name().length()>50)
                throw ApiException.badRequest("模板信息无效");
            validate(item,!key.endsWith(".shared"));
        }
    }
    private static void validate(Template item, boolean admin) {
        ReportEngine.validate(item.config(),admin);
        if (item.ledger()!=null && !(item.config().source().equals("attendance") &&
                Set.of("weekly","monthly","semester").contains(item.ledger())))
            throw ApiException.badRequest("台账类型无效");
    }
    public Versioned<Library> read(boolean shared) {
        boolean admin=authorize();
        var saved=store.read(key(shared),Library.class,EMPTY);
        var visible=saved.value().items().stream().filter(t -> {
            try { validate(t,admin && !shared); return true; }
            catch (ApiException denied) { return false; }
        }).toList();
        return new Versioned<>(saved.revision(),new Library(visible));
    }
    @Transactional
    public Versioned<Library> change(boolean shared,Change change) {
        boolean admin=authorize();
        String key=key(shared);
        var current=store.read(key,Library.class,EMPTY);
        if (change==null || !current.revision().equals(change.revision()))
            throw ApiException.conflict("模板已更新，请刷新后再试");
        var items=new ArrayList<>(current.value().items());
        String id=change.id();
        if (id!=null) {
            var old=items.stream().filter(t -> t.id().equals(change.id())).findFirst()
                    .orElseThrow(()->ApiException.notFound("模板不存在"));
            validate(old,admin && !shared);
            items.remove(old);
        } else if (change.remove()) throw ApiException.badRequest("请选择要删除的模板");
        if (!change.remove()) {
            var item=new Template(id==null ? UUID.randomUUID().toString() : id,
                    Objects.toString(change.name(),"").trim(),change.config(),change.ledger());
            validate(item,admin && !shared);
            if (items.stream().anyMatch(t -> t.name().equals(item.name()))) throw ApiException.conflict("模板名称重复");
            items.add(item);
        }
        Library next=new Library(List.copyOf(items));
        validateRestore(key,next);
        store.update(key,change.revision(),next,Library.class,EMPTY);
        return read(shared);
    }
}
