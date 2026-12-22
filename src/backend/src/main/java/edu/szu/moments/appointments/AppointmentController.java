package edu.szu.moments.appointments;

import edu.szu.moments.api.ApiResponse;
import edu.szu.moments.api.PageData;
import edu.szu.moments.appointments.AppointmentModels.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/appointments")
public class AppointmentController {
    private final AppointmentService service;
    public AppointmentController(AppointmentService service) { this.service = service; }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AppointmentView> create(@RequestBody CreateRequest request) {
        return ApiResponse.ok(service.create(request));
    }

    @GetMapping
    public ApiResponse<PageData<AppointmentView>> list(@RequestParam(defaultValue = "1") int page,
                                                       @RequestParam(defaultValue = "10") int pageSize) {
        return ApiResponse.ok(service.listPublic(page, pageSize));
    }

    @GetMapping("/mine")
    public ApiResponse<PageData<AppointmentView>> mine(@RequestParam(defaultValue = "1") int page,
                                                       @RequestParam(defaultValue = "10") int pageSize) {
        return ApiResponse.ok(service.listMine(page, pageSize));
    }

    @GetMapping("/registrations/me")
    public ApiResponse<PageData<AppointmentParticipationView>> myRegistrations(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize) {
        return ApiResponse.ok(service.listMyRegistrations(page, pageSize));
    }

    @GetMapping("/{id}")
    public ApiResponse<AppointmentView> detail(@PathVariable long id) {
        return ApiResponse.ok(service.detail(id));
    }

    @PatchMapping("/{id}")
    public ApiResponse<AppointmentView> update(@PathVariable long id, @RequestBody UpdateRequest request) {
        return ApiResponse.ok(service.update(id, request));
    }

    @PatchMapping("/{id}/status")
    public ApiResponse<AppointmentView> setStatus(@PathVariable long id, @RequestBody StatusRequest request) {
        return ApiResponse.ok(service.setStatus(id, request));
    }

    @PostMapping("/{id}/registrations")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<RegistrationView> register(@PathVariable long id,
                                                  @RequestBody(required = false) RegistrationRequest request) {
        return ApiResponse.ok(service.register(id, request));
    }

    @GetMapping("/{id}/registrations/me")
    public ApiResponse<RegistrationView> myRegistration(@PathVariable long id) {
        return ApiResponse.ok(service.myRegistration(id));
    }

    @GetMapping("/{id}/registrations")
    public ApiResponse<PageData<RegistrationView>> registrations(
            @PathVariable long id,
            @RequestParam(required = false) RegistrationStatus status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize) {
        return ApiResponse.ok(service.listRegistrations(id, status, page, pageSize));
    }

    @PatchMapping("/{id}/registrations/{registrationId}")
    public ApiResponse<RegistrationView> review(@PathVariable long id, @PathVariable long registrationId,
                                                @RequestBody ReviewRequest request) {
        return ApiResponse.ok(service.review(id, registrationId, request));
    }

    @DeleteMapping("/{id}/registrations/{registrationId}")
    public ApiResponse<RegistrationView> cancel(@PathVariable long id, @PathVariable long registrationId) {
        return ApiResponse.ok(service.cancel(id, registrationId));
    }

    @PostMapping("/{id}/attendance")
    public ApiResponse<AttendanceView> markArrived(@PathVariable long id,
                                                   @RequestBody AttendanceMarkRequest request) {
        return ApiResponse.ok(service.markArrived(id, request));
    }

    @GetMapping("/{id}/attendance")
    public ApiResponse<PageData<AttendanceView>> attendance(@PathVariable long id,
                                                            @RequestParam(defaultValue = "1") int page,
                                                            @RequestParam(defaultValue = "10") int pageSize) {
        return ApiResponse.ok(service.listAttendance(id, page, pageSize));
    }

    /** 名额容量调整；保留旧 inventory-adjustments 路径兼容已有页面。 */
    @PostMapping({"/{id}/inventory-adjustments", "/{id}/slot-adjustments"})
    public ApiResponse<AppointmentView> adjustInventory(@PathVariable long id,
                                                         @RequestBody InventoryAdjustmentRequest request) {
        return ApiResponse.ok(service.adjustInventory(id, request));
    }

    @GetMapping({"/{id}/inventory-adjustments", "/{id}/slot-adjustments"})
    public ApiResponse<PageData<InventoryAdjustmentView>> inventoryLogs(
            @PathVariable long id,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize) {
        return ApiResponse.ok(service.listInventoryLogs(id, page, pageSize));
    }

    /** 物品剩余库存，不由报名名额推导，不提供预定/订单/支付。 */
    @PostMapping("/{id}/item-inventory-adjustments")
    public ApiResponse<ItemInventoryView> adjustItemInventory(@PathVariable long id,
                                                              @RequestBody InventoryAdjustmentRequest request) {
        return ApiResponse.ok(service.adjustItemInventory(id, request));
    }

    @GetMapping("/{id}/item-inventory-adjustments")
    public ApiResponse<PageData<ItemInventoryAdjustmentView>> itemInventoryLogs(
            @PathVariable long id,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize) {
        return ApiResponse.ok(service.listItemInventoryAdjustments(id, page, pageSize));
    }
}
