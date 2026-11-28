/**
 * The appointment time slots for one doctor on one day: the whole day, 12:00 AM to midnight, every slotDuration
 * minutes. A slot is "past" when the day is today and it has started, and "booked" when it overlaps one of the
 * doctor's appointments that day (apptTime / apptEndTime as "HH:mm:ss").
 */
export function buildTimeSlots({ slotDuration = 30, apptDate, doctorAppointments = [], now = new Date() }) {
    const toMin = (t) => { const [hh, mm] = t.split(":").map(Number); return hh * 60 + mm; };
    const localNow = new Date(now.getTime() - now.getTimezoneOffset() * 60000);
    const isToday = apptDate === localNow.toISOString().split("T")[0];
    const currentMin = now.getHours() * 60 + now.getMinutes();
    const slots = [];
    for (let totalMin = 0; totalMin < 24 * 60; totalMin += slotDuration) {
        const h = Math.floor(totalMin / 60);
        const m = totalMin % 60;
        const timeStr = `${String(h).padStart(2, "0")}:${String(m).padStart(2, "0")}:00`;
        const hour12 = h > 12 ? h - 12 : h === 0 ? 12 : h;
        const displayTime = `${String(hour12).padStart(2, "0")}:${String(m).padStart(2, "0")} ${h >= 12 ? "PM" : "AM"}`;
        const slotEnd = totalMin + slotDuration;
        const isPast = isToday && totalMin <= currentMin;
        const isBooked = doctorAppointments.some((a) => {
            if (!a.apptTime) return false;
            const aStart = toMin(a.apptTime);
            const aEnd = a.apptEndTime ? toMin(a.apptEndTime) : aStart + slotDuration;
            return totalMin < aEnd && slotEnd > aStart;
        });
        slots.push({ timeStr, displayTime, isBooked, isPast });
    }
    return slots;
}
