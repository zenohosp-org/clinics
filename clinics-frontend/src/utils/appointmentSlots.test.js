import { describe, it, expect } from "vitest";
import { buildTimeSlots } from "./appointmentSlots";

describe("buildTimeSlots", () => {
    it("lists the whole day, 12:00 AM to 11:30 PM, every 30 minutes", () => {
        const slots = buildTimeSlots({ apptDate: "2030-01-01", now: new Date(2026, 0, 1, 10, 0) });
        expect(slots).toHaveLength(48);
        expect(slots[0]).toMatchObject({ timeStr: "00:00:00", displayTime: "12:00 AM" });
        expect(slots[24]).toMatchObject({ timeStr: "12:00:00", displayTime: "12:00 PM" });
        expect(slots[47]).toMatchObject({ timeStr: "23:30:00", displayTime: "11:30 PM" });
        expect(slots.every((s) => !s.isPast && !s.isBooked)).toBe(true);
    });

    it("follows the doctor's slot length", () => {
        expect(buildTimeSlots({ slotDuration: 15, apptDate: "2030-01-01" })).toHaveLength(96);
    });

    it("marks slots that have started today as past, and overlaps with an appointment as booked", () => {
        const now = new Date(2026, 10, 28, 13, 10);
        const today = new Date(now.getTime() - now.getTimezoneOffset() * 60000).toISOString().split("T")[0];
        const slots = buildTimeSlots({ apptDate: today, now,
            doctorAppointments: [{ apptTime: "15:00:00", apptEndTime: "16:00:00" }, { apptTime: "23:30:00" }] });
        const at = (t) => slots.find((s) => s.timeStr === t);
        expect(at("13:00:00").isPast).toBe(true);
        expect(at("13:30:00").isPast).toBe(false);
        expect(at("15:00:00").isBooked).toBe(true);
        expect(at("15:30:00").isBooked).toBe(true);
        expect(at("16:00:00").isBooked).toBe(false);
        expect(at("23:30:00").isBooked).toBe(true);
    });
});
