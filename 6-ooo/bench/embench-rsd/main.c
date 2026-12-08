/* Embench main with RSD fair-IPC serial report (CA2026). */
#include "support.h"
#include "rsd-serial.h"

extern unsigned ca2026_measured_cycles;
extern unsigned ca2026_measured_instret;

static void serial_out_char(char val)
{
  while (!rsd_serial_try_write((unsigned char)val)) {
  }
}

static void serial_out_hex(unsigned val)
{
  static const char *dig = "0123456789abcdef";
  for (int i = 7; i >= 0; i--)
    serial_out_char(dig[(val >> (i * 4)) & 0xf]);
}

static void serial_puts(const char *s)
{
  while (*s)
    serial_out_char(*s++);
}

int __attribute__((used))
main(int argc __attribute__((unused)), char *argv[] __attribute__((unused)))
{
  int i;
  volatile int result;
  int correct;

  initialise_board();
  initialise_benchmark();
  warm_caches(WARMUP_HEAT);

  start_trigger();
  result = benchmark();
  stop_trigger();

  correct = verify_benchmark(result);

  /* Timed-region fair IPC (D-043 style). */
  serial_puts("RSD benchmark: iterations=1 cycles=0x");
  serial_out_hex(ca2026_measured_cycles);
  serial_puts(" instret=0x");
  serial_out_hex(ca2026_measured_instret);
  serial_out_char('\n');
  if (correct)
    serial_puts("Embench verify: OK\n");
  else
    serial_puts("Embench verify: FAIL\n");

  return (!correct);
}
