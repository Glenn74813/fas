package ph.gov.pcso.fas.fixedassets.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Photos of property (TOR 22.4.5, 22.4.6) and the live activity feed (TOR 22.2.1); the files themselves are downloaded from /api/v1/attachments/{fileId}/content. */
@RestController
@RequestMapping("/api/v1/property")
class AssetImageController {

    private final AssetImageService images;
    private final PropertyFeed feed;
    private final ph.gov.pcso.fas.shared.time.BusinessClock clock;

    AssetImageController(AssetImageService images, PropertyFeed feed, ph.gov.pcso.fas.shared.time.BusinessClock clock) {
        this.images = images;
        this.feed = feed;
        this.clock = clock;
    }

    /** The live status of property transactions (TOR 22.2.1); {@code after} is the cursor from the previous answer. */
    @GetMapping("/feed")
    public PropertyFeed.Feed feed(@RequestParam(required = false) Long after) {
        return feed.feed(after, clock.now());
    }

    @GetMapping("/assets/{id}/images")
    public AssetImageService.Gallery gallery(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean withRemoved) {
        return images.gallery(id, withRemoved);
    }

    @PostMapping(value = "/assets/{id}/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public AssetImageService.ImageView upload(@PathVariable UUID id, @RequestPart("file") MultipartFile file,
            @RequestParam(required = false) String caption,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate takenOn) throws IOException {
        return images.upload(id, file.getOriginalFilename(), file.getSize(), file.getInputStream(), caption, takenOn);
    }

    record Reason(@NotBlank @Size(max = 500) String reason) {
    }

    @PostMapping("/images/{imageId}/remove")
    public AssetImageService.ImageView remove(@PathVariable UUID imageId, @Valid @RequestBody Reason body) {
        return images.remove(imageId, body.reason());
    }
}
