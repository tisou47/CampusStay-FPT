package vn.fpt.campusstay.controller.inventory;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import vn.fpt.campusstay.service.inventory.CampusBlockService;

/**
 * {@code GET /campus/blocks} — every signed-in role (the student campus map): each Block's gender, Floors, Room
 * Classes per Floor in the current Term and Room Types. General facts only, no occupancy or people.
 */
@RestController
class CampusBlockController {

    private final CampusBlockService blocks;

    CampusBlockController(CampusBlockService blocks) {
        this.blocks = blocks;
    }

    @GetMapping("/campus/blocks")
    CampusBlockService.CampusBlocks blocks() {
        return blocks.blocks();
    }
}
