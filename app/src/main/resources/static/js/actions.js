const LINK_FIELDS = ['title', 'url', 'description', 'status', 'category'];
const LINK_LOOKUP = { label: 'New category', name: 'categoryId' };

const plural = (count) => (count === '1' ? '' : 's');

const categoryUrl =
    (action) =>
    ({ category }) =>
        `/admin/categories/${category}/${action}`;

const linksNoun = ({ links }) => `${links.length} link${plural(String(links.length))}`;

const linkUrl =
    (suffix = '') =>
    ({ link }) =>
        `/admin/links/${link.id}${suffix}`;

export const ACTIONS = {
    rename: {
        title: 'Rename category',
        confirm: 'Save to MySQL',
        fields: ['name'],
        url: categoryUrl('rename'),
        note: ({ count }) => `${count} link${plural(count)} under this category. Elasticsearch stores its name in each link's document.`,
        prefill: ({ name }) => ({ name }),
    },
    move: {
        title: 'Move category',
        confirm: 'Save to MySQL',
        fields: ['parent'],
        lookup: { label: 'New parent', name: 'parentId' },
        moving: ({ category }) => category,
        url: categoryUrl('move'),
        note: () => 'Every category and link under it gets a new path.',
    },
    addCategory: {
        title: 'New subcategory',
        confirm: 'Save to MySQL',
        fields: ['name'],
        url: categoryUrl('children'),
    },
    deleteCategory: {
        title: 'Delete category',
        confirm: 'Delete from MySQL',
        danger: true,
        fields: [],
        url: categoryUrl('delete'),
        note: ({ total }) => `Delete this category and its ${total} link${plural(total)}? This cannot be undone.`,
    },
    addLink: {
        title: 'New link',
        confirm: 'Save to MySQL',
        fields: LINK_FIELDS,
        lookup: LINK_LOOKUP,
        url: categoryUrl('links'),
        prefill: ({ path }) => ({ path }),
    },
    editLink: {
        title: 'Edit link',
        confirm: 'Save to MySQL',
        fields: LINK_FIELDS,
        lookup: LINK_LOOKUP,
        url: linkUrl(),
        prefill: ({ link }) => link,
        adds: ({ link }) => ({ openedIn: link.filedIn }),
    },
    deleteLink: {
        title: 'Delete link',
        confirm: 'Delete from MySQL',
        danger: true,
        fields: [],
        url: linkUrl('/delete'),
        note: () => 'Delete this link? This cannot be undone.',
    },
    approveLinks: {
        bulk: true,
        url: () => '/admin/links/approve',
    },
    rejectLinks: {
        bulk: true,
        url: () => '/admin/links/reject',
    },
    moveLinks: {
        title: 'Move links',
        confirm: 'Save to MySQL',
        bulk: true,
        fields: ['parent'],
        lookup: LINK_LOOKUP,
        url: () => '/admin/links/move',
        note: (current) => `Move ${linksNoun(current)} to another category.`,
    },
    deleteLinks: {
        title: 'Delete links',
        confirm: 'Delete from MySQL',
        bulk: true,
        danger: true,
        fields: [],
        url: () => '/admin/links/delete',
        note: (current) => `Delete ${linksNoun(current)}? This cannot be undone.`,
    },
    approve: {
        title: 'Approve pending links',
        confirm: 'Approve in MySQL',
        fields: [],
        url: categoryUrl('approve'),
        note: ({ pending }) => `Approve ${pending} pending link${plural(pending)} filed directly in this category?`,
    },
    rebuild: {
        title: 'Rebuild search index',
        confirm: 'Rebuild',
        fields: [],
        rebuild: true,
        url: () => '/admin/rebuild',
        note: () => 'Rebuild the search index from MySQL? MySQL is not touched. The site answers from MySQL until it ends.',
    },
};
