// SPDX-License-Identifier: GPL-3.0-or-later
#include <stdbool.h>

#ifdef __cplusplus
extern "C" {
#endif

bool cocoaStart(void);
bool cocoaSend(const char *command);
// Single consumer. The returned buffer lives until the next read.
const char *cocoaReceive(int timeoutMillis);

#ifdef __cplusplus
}
#endif
