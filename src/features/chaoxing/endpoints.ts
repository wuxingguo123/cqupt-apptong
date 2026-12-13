export const catalogUrl = 'https://mooc1-api.chaoxing.com/mycourse/backclazzdata?view=json'
export const activityOrigin = 'https://mobilelearn.chaoxing.com'
export const homeworkListUrl = 'https://mooc1-api.chaoxing.com/work/stu-work'
export const loginUrl = 'https://passport2.chaoxing.com/login?newversion=true&fid=0&refer=https%3A%2F%2Fi.chaoxing.com%2Fbase'

const courseHosts = '(?:mooc1-api|mooc1|mooc1-2|mooc2-ans|mobilelearn)\\.chaoxing\\.com'
const courseAddress = new RegExp(`^https://${courseHosts}/[^\\s\\\\#]*$`)
const homeworkAddress = new RegExp(`^https://${courseHosts}/(?:mooc-ans/|mooc2-ans/)?(?:mooc2/)?work/[a-zA-Z0-9/_-]+\\?[^\\s\\\\#]+$`)
const homeworkMessageAddress = /^https:\/\/mooc1-api\.chaoxing\.com\/mooc-ans\/android\/mtaskmsgspecial\?[^\s\\#]+$/
const loginAddress = /^https:\/\/(?:passport2|passport2-api|sso)\.chaoxing\.com\//

export function isCourseAddress(url: string) {
  return courseAddress.test(url)
}

export function isLoginAddress(url: string) {
  return loginAddress.test(url)
}

export function queryValue(url: string, name: string) {
  const query = url.split('?')[1] ?? ''
  const match = query.split('&').find(field => field.startsWith(`${name}=`))
  return match?.slice(name.length + 1) ?? ''
}

export function homeworkUrl(value: string) {
  const url = value.trim().replace(/^http:\/\//i, 'https://')
  const absolute = url.startsWith('//') ? `https:${url}` : url.startsWith('/') ? `https://mooc1-api.chaoxing.com${url}` : url
  const id = queryValue(absolute, 'taskrefId') || queryValue(absolute, 'workId')
  return (homeworkAddress.test(absolute) || homeworkMessageAddress.test(absolute)) && /^[1-9]\d*$/.test(id)
    ? absolute : ''
}
