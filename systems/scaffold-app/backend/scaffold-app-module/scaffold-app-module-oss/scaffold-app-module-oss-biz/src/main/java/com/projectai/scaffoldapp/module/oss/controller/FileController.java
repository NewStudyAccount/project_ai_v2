package com.projectai.scaffoldapp.module.oss.controller;

import com.projectai.scaffoldapp.common.web.Pages;
import com.projectai.scaffoldapp.module.oss.service.*;
import com.projectai.scaffoldapp.module.system.api.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import java.util.Set;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;
import static com.projectai.scaffoldapp.module.oss.service.OssExtension.*;

@RestController
@RequestMapping("/api/scaffold-app/v1/oss/files")
public class FileController {
    private final FileQueries queries;
    private final FileWriter writer;
    private final FileCleanup cleanup;
    public FileController(FileQueries queries,FileWriter writer,FileCleanup cleanup) {
        this.queries=queries; this.writer=writer; this.cleanup=cleanup;
    }

    @GetMapping @Guard(FILE)
    Object list(@RequestAttribute Actor actor,@RequestParam(defaultValue="") String q,
                @RequestParam(required=false) String storageId,@RequestParam(required=false) FileQueries.Type fileType,
                @RequestParam(required=false) FileQueries.State state,@RequestParam(required=false) String cursor,
                @RequestParam(defaultValue="8") int limit) {
        return queries.list(actor,q,storageId,fileType,state,cursor,limit);
    }

    @GetMapping("/options") @Guard(FILE)
    Object options(@RequestAttribute Actor actor) { return queries.options(actor); }

    @GetMapping("/{id}") @Guard(FILE)
    Object detail(@RequestAttribute Actor actor,@PathVariable String id) {
        var view=queries.detail(actor,localId(id));
        return Pages.tagged(view,view.version());
    }

    @GetMapping("/{id}/references") @Guard(value={FILE,REFERENCES},combination=Guard.Combination.ALL)
    Object references(@RequestAttribute Actor actor,@PathVariable String id,@RequestParam(required=false) String cursor,
                      @RequestParam(defaultValue="8") int limit) {
        return queries.references(actor,localId(id),cursor,limit);
    }

    @PostMapping(consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    @Guard(value={FILE,UPLOAD},combination=Guard.Combination.ALL)
    Object upload(@RequestAttribute Actor actor,MultipartHttpServletRequest request) {
        MultipartFile file=request.getFile("file");
        check(file!=null && request.getMultiFileMap().size()==1 && request.getFiles("file").size()==1
            && request.getParameterMap().keySet().equals(Set.of("storageId","reason"))
            && request.getParameterValues("storageId").length==1 && request.getParameterValues("reason").length==1,400);
        long id=writer.upload(actor,localId(request.getParameter("storageId")),file.getOriginalFilename(),
                file.getContentType(),file::getInputStream,request.getParameter("reason"));
        var view=queries.detail(actor,id);
        return Pages.tagged(view,view.version());
    }

    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    @Guard(value={FILE,DELETE},combination=Guard.Combination.ALL)
    void delete(@RequestAttribute Actor actor,@PathVariable String id,@RequestBody StorageController.Reason input,
                @RequestHeader(value="If-Match",required=false) String tag) {
        cleanup.delete(actor,localId(id),tag,input.reason());
    }
}
