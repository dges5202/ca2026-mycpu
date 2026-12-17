/* MyCPU OoO CoreMark port — same External rev as RSD (d5fad6bd). */
#ifndef MYCPU_CORE_PORTME_H
#define MYCPU_CORE_PORTME_H

#include <stddef.h>
#define HAS_FLOAT 0
#define HAS_TIME_H 0
#define USE_CLOCK 0
#define MAIN_HAS_NOARGC 1
#define FLAGS_STR "-O3 -fno-builtin"
#include "barebones/core_portme.h"

#endif
