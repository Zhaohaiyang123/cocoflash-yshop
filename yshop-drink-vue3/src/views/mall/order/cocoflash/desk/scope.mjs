// Each new intent owns its own response, including another request for the same order.
export function createRequestScope() {
  let generation = 0
  return {
    begin() { return ++generation },
    invalidate() { generation++ },
    owns(ticket) { return ticket === generation }
  }
}
