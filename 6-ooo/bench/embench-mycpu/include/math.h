/* Minimal math.h for the MyCPU Embench build (no libm). Only what huffbench / wikisort include. */
#ifndef MYCPU_MATH_H
#define MYCPU_MATH_H
/* wikisort calls sqrt() on an integral value and truncates the result to long:
   return floor(sqrt(x)) computed with integers, so no soft-float is needed. */
static inline double sqrt(double x)
{
  unsigned long v = (unsigned long)x, r = 0, bit = 1UL << 30;
  while (bit > v) bit >>= 2;
  while (bit) {
    if (v >= r + bit) { v -= r + bit; r = (r >> 1) + bit; }
    else r >>= 1;
    bit >>= 2;
  }
  return (double)r;
}
#endif
